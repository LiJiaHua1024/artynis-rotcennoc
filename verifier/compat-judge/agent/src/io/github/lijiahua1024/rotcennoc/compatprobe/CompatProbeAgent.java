package io.github.lijiahua1024.rotcennoc.compatprobe;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;

import java.io.IOException;
import java.lang.instrument.ClassFileTransformer;
import java.lang.instrument.Instrumentation;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.ProtectionDomain;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Lightweight post-Mixin Java agent for the compat judge (D33, task 30 items 2 & 3).
 *
 * <p>Uses only JDK + boot-layer ASM (no Gson), so it runs cleanly on both Fabric KnotClassLoader
 * and Forge ModLauncher/JPMS without split packages. Instruments every {@code @MixinMerged} target
 * mod handler (and Forge target event listener) to record execution counts and return/CallbackInfo
 * values in {@link CompatProbeRuntime}.
 */
public final class CompatProbeAgent {
    private static final String RUNTIME = "io/github/lijiahua1024/rotcennoc/compatprobe/CompatProbeRuntime";
    private static final String MIXIN_MERGED_DESC = "Lorg/spongepowered/asm/mixin/transformer/meta/MixinMerged;";
    private static final String CI_DESC = "Lorg/spongepowered/asm/mixin/injection/callback/CallbackInfo;";
    private static final String CIR_DESC = "Lorg/spongepowered/asm/mixin/injection/callback/CallbackInfoReturnable;";

    private record MixinHandlerSpec(
            String id,
            String mixinDot,
            String handlerName,
            String annotation,
            String targetMethodInter,
            String targetMethodSrg
    ) {}

    private record ForgeHandlerSpec(
            String id,
            String classInternal,
            String methodName,
            String methodDesc
    ) {}

    private static volatile Instrumentation instrumentation;
    private static final Set<String> WATCH_CLASSES = new HashSet<>();
    private static final Map<String, List<MixinHandlerSpec>> HANDLERS_BY_MIXIN = new HashMap<>();
    private static final Map<String, List<ForgeHandlerSpec>> FORGE_HANDLERS_BY_CLASS = new HashMap<>();

    private CompatProbeAgent() {
    }

    public static void premain(String agentArgs, Instrumentation inst) throws IOException {
        instrumentation = inst;
        if (agentArgs == null || agentArgs.isBlank()) {
            return;
        }
        Path cfg = Path.of(agentArgs.trim());
        if (!Files.isRegularFile(cfg)) {
            return;
        }
        for (String raw : Files.readAllLines(cfg, StandardCharsets.UTF_8)) {
            String line = raw.trim();
            if (line.isEmpty() || line.startsWith("#")) {
                continue;
            }
            int eq = line.indexOf('=');
            if (eq <= 0) {
                continue;
            }
            String key = line.substring(0, eq);
            String val = line.substring(eq + 1);
            switch (key) {
                case "out" -> CompatProbeRuntime.setOutPath(val);
                case "watch" -> WATCH_CLASSES.add(val);
                case "handler" -> {
                    String[] parts = val.split("\\|", 6);
                    if (parts.length == 6) {
                        MixinHandlerSpec spec = new MixinHandlerSpec(
                                parts[0], parts[1], parts[2], parts[3], parts[4], parts[5]);
                        HANDLERS_BY_MIXIN.computeIfAbsent(spec.mixinDot(), k -> new ArrayList<>()).add(spec);
                        CompatProbeRuntime.registerSlot(spec.id());
                    }
                }
                case "forgeHandler" -> {
                    String[] parts = val.split("\\|", 4);
                    if (parts.length == 4) {
                        ForgeHandlerSpec spec = new ForgeHandlerSpec(parts[0], parts[1], parts[2], parts[3]);
                        FORGE_HANDLERS_BY_CLASS.computeIfAbsent(spec.classInternal(), k -> new ArrayList<>()).add(spec);
                        WATCH_CLASSES.add(spec.classInternal());
                        CompatProbeRuntime.registerSlot(spec.id());
                    }
                }
                default -> {
                }
            }
        }

        Runtime.getRuntime().addShutdownHook(new Thread(CompatProbeRuntime::flush, "ArtynisCompatProbeFlush"));

        inst.addTransformer(new ClassFileTransformer() {
            @Override
            public byte[] transform(Module module, ClassLoader loader, String className,
                                    Class<?> classBeingRedefined, ProtectionDomain protectionDomain,
                                    byte[] classfileBuffer) {
                if (classBeingRedefined != null || className == null || classfileBuffer == null) {
                    return null;
                }
                if (!WATCH_CLASSES.contains(className)) {
                    return null;
                }
                try {
                    if (module != null) {
                        ensureModuleReadsBootstrapUnnamed(module);
                    }
                    return instrumentClass(className, classfileBuffer);
                } catch (Throwable t) {
                    CompatProbeRuntime.recordError(className + ": " + t);
                    System.err.println("[CompatProbeAgent] Failed on " + className + ": " + t);
                    return null;
                }
            }
        }, false);
    }

    private static void ensureModuleReadsBootstrapUnnamed(Module targetMod) {
        Instrumentation inst = instrumentation;
        if (inst == null || targetMod == null) {
            return;
        }
        Module bootUnnamed = CompatProbeRuntime.class.getModule();
        if (targetMod.isNamed() && !targetMod.canRead(bootUnnamed)) {
            inst.redefineModule(
                    targetMod,
                    Set.of(bootUnnamed),
                    Collections.emptyMap(),
                    Collections.emptyMap(),
                    Collections.emptySet(),
                    Collections.emptyMap()
            );
        }
    }

    private static byte[] instrumentClass(String className, byte[] bytes) {
        ClassReader cr = new ClassReader(bytes);
        ClassNode cn = new ClassNode();
        cr.accept(cn, 0);
        if (cn.methods == null || cn.methods.isEmpty()) {
            return null;
        }
        List<ForgeHandlerSpec> forgeSpecs = FORGE_HANDLERS_BY_CLASS.get(className);
        boolean modified = false;

        for (MethodNode mn : cn.methods) {
            if ((mn.access & (Opcodes.ACC_ABSTRACT | Opcodes.ACC_NATIVE)) != 0
                    || mn.instructions == null || mn.instructions.size() == 0) {
                continue;
            }
            List<Integer> slots = new ArrayList<>();
            String mergedMixin = extractMixinMergedOwner(mn);
            if (mergedMixin != null) {
                List<MixinHandlerSpec> specs = HANDLERS_BY_MIXIN.get(mergedMixin);
                if (specs != null) {
                    for (MixinHandlerSpec spec : specs) {
                        if (matchesMergedHandler(mn, spec)) {
                            slots.add(CompatProbeRuntime.registerSlot(spec.id()));
                            CompatProbeRuntime.recordInstrumented(className + "#" + mn.name + " -> " + spec.id());
                        }
                    }
                }
            }
            if (forgeSpecs != null) {
                for (ForgeHandlerSpec spec : forgeSpecs) {
                    if (spec.methodName().equals(mn.name) && spec.methodDesc().equals(mn.desc)) {
                        slots.add(CompatProbeRuntime.registerSlot(spec.id()));
                        CompatProbeRuntime.recordInstrumented(className + "#" + mn.name + " -> " + spec.id());
                    }
                }
            }
            if (!slots.isEmpty()) {
                instrumentMethod(mn, slots);
                modified = true;
            }
        }
        if (!modified) {
            return null;
        }
        ClassWriter cw = new ClassWriter(cr, ClassWriter.COMPUTE_MAXS);
        cn.accept(cw);
        return cw.toByteArray();
    }

    private static boolean matchesMergedHandler(MethodNode mn, MixinHandlerSpec spec) {
        if ("@Overwrite".equals(spec.annotation())) {
            String sig = mn.name + mn.desc;
            return sig.equals(spec.targetMethodInter()) || sig.equals(spec.targetMethodSrg())
                    || mn.name.equals(spec.handlerName());
        }
        return mn.name.equals(spec.handlerName()) || mn.name.endsWith("$" + spec.handlerName());
    }

    private static void instrumentMethod(MethodNode mn, List<Integer> slots) {
        InsnList entry = new InsnList();
        for (int slot : slots) {
            entry.add(new LdcInsnNode(slot));
            entry.add(new MethodInsnNode(Opcodes.INVOKESTATIC, RUNTIME, "onEnter", "(I)V", false));
        }
        mn.instructions.insert(entry);

        Type retType = Type.getReturnType(mn.desc);
        int callbackSlot = retType.getSort() == Type.VOID ? findCallbackInfoVarSlot(mn) : -1;

        for (AbstractInsnNode insn : mn.instructions.toArray()) {
            int op = insn.getOpcode();
            if (op < Opcodes.IRETURN || op > Opcodes.RETURN) {
                continue;
            }
            InsnList beforeReturn = new InsnList();
            for (int slot : slots) {
                emitReturnProbe(beforeReturn, slot, op, retType, callbackSlot);
            }
            mn.instructions.insertBefore(insn, beforeReturn);
        }
    }

    private static void emitReturnProbe(InsnList out, int slot, int returnOp, Type retType, int callbackSlot) {
        if (returnOp == Opcodes.RETURN) {
            if (callbackSlot >= 0) {
                out.add(new LdcInsnNode(slot));
                out.add(new VarInsnNode(Opcodes.ALOAD, callbackSlot));
                out.add(new MethodInsnNode(Opcodes.INVOKESTATIC, RUNTIME, "onReturnCallback",
                        "(ILjava/lang/Object;)V", false));
            } else {
                out.add(new LdcInsnNode(slot));
                out.add(new MethodInsnNode(Opcodes.INVOKESTATIC, RUNTIME, "onReturnVoid", "(I)V", false));
            }
            return;
        }
        if (returnOp == Opcodes.IRETURN) {
            out.add(new InsnNode(Opcodes.DUP));
            out.add(new LdcInsnNode(slot));
            out.add(new InsnNode(Opcodes.SWAP));
            if (retType.getSort() == Type.BOOLEAN) {
                out.add(new MethodInsnNode(Opcodes.INVOKESTATIC, RUNTIME, "onReturnBoolean", "(IZ)V", false));
            } else {
                out.add(new MethodInsnNode(Opcodes.INVOKESTATIC, RUNTIME, "onReturnInt", "(II)V", false));
            }
        } else if (returnOp == Opcodes.FRETURN) {
            out.add(new InsnNode(Opcodes.DUP));
            out.add(new LdcInsnNode(slot));
            out.add(new InsnNode(Opcodes.SWAP));
            out.add(new MethodInsnNode(Opcodes.INVOKESTATIC, RUNTIME, "onReturnFloat", "(IF)V", false));
        } else if (returnOp == Opcodes.LRETURN) {
            out.add(new InsnNode(Opcodes.DUP2));
            out.add(new LdcInsnNode(slot));
            out.add(new MethodInsnNode(Opcodes.INVOKESTATIC, RUNTIME, "onReturnLong", "(JI)V", false));
        } else if (returnOp == Opcodes.DRETURN) {
            out.add(new InsnNode(Opcodes.DUP2));
            out.add(new LdcInsnNode(slot));
            out.add(new MethodInsnNode(Opcodes.INVOKESTATIC, RUNTIME, "onReturnDouble", "(DI)V", false));
        } else if (returnOp == Opcodes.ARETURN) {
            out.add(new InsnNode(Opcodes.DUP));
            out.add(new LdcInsnNode(slot));
            out.add(new InsnNode(Opcodes.SWAP));
            out.add(new MethodInsnNode(Opcodes.INVOKESTATIC, RUNTIME, "onReturnObject",
                    "(ILjava/lang/Object;)V", false));
        }
    }

    private static int findCallbackInfoVarSlot(MethodNode mn) {
        int slot = (mn.access & Opcodes.ACC_STATIC) != 0 ? 0 : 1;
        for (Type arg : Type.getArgumentTypes(mn.desc)) {
            String d = arg.getDescriptor();
            if (CI_DESC.equals(d) || CIR_DESC.equals(d)) {
                return slot;
            }
            slot += arg.getSize();
        }
        return -1;
    }

    private static String extractMixinMergedOwner(MethodNode mn) {
        List<AnnotationNode> all = new ArrayList<>();
        if (mn.visibleAnnotations != null) {
            all.addAll(mn.visibleAnnotations);
        }
        if (mn.invisibleAnnotations != null) {
            all.addAll(mn.invisibleAnnotations);
        }
        for (AnnotationNode an : all) {
            if (MIXIN_MERGED_DESC.equals(an.desc) && an.values != null) {
                for (int i = 0; i + 1 < an.values.size(); i += 2) {
                    if ("mixin".equals(an.values.get(i)) && an.values.get(i + 1) instanceof String s) {
                        return s;
                    }
                }
            }
        }
        return null;
    }
}
