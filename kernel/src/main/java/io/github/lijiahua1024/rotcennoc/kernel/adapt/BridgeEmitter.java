package io.github.lijiahua1024.rotcennoc.kernel.adapt;

import org.objectweb.asm.Handle;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.*;

import java.util.*;

/**
 * Emits verified linear (branch-free) synthetic bridge methods inside a Mixin ClassNode so
 * signature-adapting rules (R1, R3, R4) can forward Forge-site arguments/locals to the original
 * Mixin handler without altering the original handler's logic or StackMapTable frames.
 */
public final class BridgeEmitter {
    private static final Set<String> COMPANION_INJECTOR_METHOD_ANNS = Set.of(
            "Lorg/spongepowered/asm/mixin/injection/Group;",
            "Lorg/spongepowered/asm/mixin/Dynamic;",
            "Lcom/llamalad7/mixinextras/expression/Definition;",
            "Lcom/llamalad7/mixinextras/expression/Definitions;",
            "Lcom/llamalad7/mixinextras/expression/Expression;",
            "Lcom/llamalad7/mixinextras/expression/Expressions;",
            "Lio/github/lijiahua1024/rotcennoc/kernel/compat/ArtynisCompatRetargeted;"
    );

    private BridgeEmitter() {}

    public static String allocateUniqueName(ClassNode mixinCn, String base, String desc) {
        if (!hasMethod(mixinCn, base, desc)) {
            return base;
        }
        for (int i = 0; i < 1000; i++) {
            String cand = "artynis$adapt$" + base + "$" + i;
            if (!hasMethod(mixinCn, cand, desc)) return cand;
        }
        return "artynis$adapt$" + base + "$" + System.nanoTime();
    }

    public static String allocateOrigName(ClassNode mixinCn, String origName, String origDesc) {
        for (int i = 0; i < 1000; i++) {
            String cand = "artynis$orig$" + origName + "$" + i;
            if (!hasMethod(mixinCn, cand, origDesc)) return cand;
        }
        return "artynis$orig$" + origName + "$" + System.nanoTime();
    }

    public static boolean hasMethod(ClassNode cn, String name, String desc) {
        if (cn.methods == null) return false;
        for (MethodNode mn : cn.methods) {
            if (mn.name.equals(name) && mn.desc.equals(desc)) return true;
        }
        return false;
    }

    /**
     * Converts {@code origMn} in-place into a private {@code @Unique} helper method renamed to
     * {@code renamedOrigName} and strips the moved injector annotation + MixinExtras parameter
     * annotations (which are transferred onto the bridge method instead).
     */
    public static void demoteOriginalToUniqueHelper(
            ClassNode mixinCn,
            MethodNode origMn,
            MethodNode dstBridge,
            String renamedOrigName,
            AnnotationNode movedInjectorAnn
    ) {
        if (dstBridge != null) {
            transferCompanionMethodAnnotations(origMn, dstBridge);
        }
        demoteOriginalToUniqueHelper(mixinCn, origMn, renamedOrigName, movedInjectorAnn);
    }

    public static void transferCompanionMethodAnnotations(MethodNode srcOrig, MethodNode dstBridge) {
        if (srcOrig == null || dstBridge == null) return;
        transferCompanionList(srcOrig.visibleAnnotations, dstBridge, true);
        transferCompanionList(srcOrig.invisibleAnnotations, dstBridge, false);
    }

    private static void transferCompanionList(List<AnnotationNode> srcList, MethodNode dstBridge, boolean visible) {
        if (srcList == null || srcList.isEmpty()) return;
        for (Iterator<AnnotationNode> it = srcList.iterator(); it.hasNext(); ) {
            AnnotationNode an = it.next();
            if (an != null && an.desc != null && COMPANION_INJECTOR_METHOD_ANNS.contains(an.desc)) {
                it.remove();
                AdaptModels.addAnnotation(dstBridge, AdaptModels.cloneAnnotation(an), visible);
            }
        }
    }

    private static void stripCompanionList(List<AnnotationNode> list) {
        if (list == null || list.isEmpty()) return;
        list.removeIf(an -> an != null && an.desc != null && COMPANION_INJECTOR_METHOD_ANNS.contains(an.desc));
    }

    public static void demoteOriginalToUniqueHelper(
            ClassNode mixinCn,
            MethodNode origMn,
            String renamedOrigName,
            AnnotationNode movedInjectorAnn
    ) {
        String oldName = origMn.name;
        String oldDesc = origMn.desc;
        demoteOriginalToUniqueHelper(origMn, renamedOrigName, movedInjectorAnn);
        if (mixinCn != null && oldName != null && !oldName.equals(renamedOrigName)) {
            rewriteIntraClassHelperReferences(
                    mixinCn,
                    oldName,
                    oldDesc,
                    renamedOrigName,
                    (origMn.access & Opcodes.ACC_STATIC) != 0,
                    (mixinCn.access & Opcodes.ACC_INTERFACE) != 0
            );
        }
    }

    private static void rewriteIntraClassHelperReferences(
            ClassNode mixinCn,
            String oldName,
            String oldDesc,
            String newName,
            boolean isStatic,
            boolean isItf
    ) {
        if (mixinCn.methods == null) return;
        int callOpcode = isStatic ? Opcodes.INVOKESTATIC : Opcodes.INVOKESPECIAL;
        int handleTag = isStatic ? Opcodes.H_INVOKESTATIC : Opcodes.H_INVOKESPECIAL;
        for (MethodNode mn : mixinCn.methods) {
            if (mn == null || mn.instructions == null) continue;
            for (AbstractInsnNode insn = mn.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                if (insn instanceof MethodInsnNode min) {
                    if (mixinCn.name.equals(min.owner) && oldName.equals(min.name) && oldDesc.equals(min.desc)) {
                        min.name = newName;
                        min.setOpcode(callOpcode);
                        min.itf = isItf;
                    }
                } else if (insn instanceof InvokeDynamicInsnNode indy && indy.bsmArgs != null) {
                    for (int i = 0; i < indy.bsmArgs.length; i++) {
                        if (indy.bsmArgs[i] instanceof Handle h
                                && mixinCn.name.equals(h.getOwner())
                                && oldName.equals(h.getName())
                                && oldDesc.equals(h.getDesc())) {
                            indy.bsmArgs[i] = new Handle(handleTag, h.getOwner(), newName, h.getDesc(), isItf);
                        }
                    }
                }
            }
        }
    }

    public static void demoteOriginalToUniqueHelper(
            MethodNode origMn,
            String renamedOrigName,
            AnnotationNode movedInjectorAnn
    ) {
        origMn.name = renamedOrigName;
        // Keep static flag; make private so Sponge Mixin merges it cleanly with unique naming
        int isStatic = origMn.access & Opcodes.ACC_STATIC;
        origMn.access = Opcodes.ACC_PRIVATE | isStatic | Opcodes.ACC_SYNTHETIC;
        AdaptModels.removeAnnotation(origMn, movedInjectorAnn);
        stripCompanionList(origMn.visibleAnnotations);
        stripCompanionList(origMn.invisibleAnnotations);
        // Strip parameter annotations (e.g. @Local/@Share) so Sponge Mixin / MixinExtras only sees them on the bridge
        origMn.visibleParameterAnnotations = null;
        origMn.invisibleParameterAnnotations = null;
        origMn.visibleAnnotableParameterCount = 0;
        origMn.invisibleAnnotableParameterCount = 0;

        if (AdaptModels.findAnnotation(origMn.visibleAnnotations, origMn.invisibleAnnotations, AdaptModels.UNIQUE_DESC) == null) {
            AdaptModels.addAnnotation(origMn, new AnnotationNode(Opcodes.ASM9, AdaptModels.UNIQUE_DESC), true);
        }
    }

    /**
     * Copies parameter annotations for selected original parameter indices into a new bridge method.
     * {@code bridgeToOrigParamIdx[bi]} is the original parameter index whose annotations should be
     * copied onto bridge parameter {@code bi}, or -1 for newly synthesized bridge parameters.
     */
    public static void copyParameterAnnotations(
            MethodNode srcOrig,
            MethodNode dstBridge,
            int[] bridgeToOrigParamIdx
    ) {
        int n = bridgeToOrigParamIdx.length;
        @SuppressWarnings("unchecked")
        List<AnnotationNode>[] vis = new List[n];
        @SuppressWarnings("unchecked")
        List<AnnotationNode>[] invis = new List[n];
        boolean anyVis = false;
        boolean anyInvis = false;

        for (int bi = 0; bi < n; bi++) {
            int oi = bridgeToOrigParamIdx[bi];
            if (oi < 0) continue;
            if (srcOrig.visibleParameterAnnotations != null && oi < srcOrig.visibleParameterAnnotations.length
                    && srcOrig.visibleParameterAnnotations[oi] != null && !srcOrig.visibleParameterAnnotations[oi].isEmpty()) {
                vis[bi] = new ArrayList<>();
                for (AnnotationNode an : srcOrig.visibleParameterAnnotations[oi]) {
                    vis[bi].add(AdaptModels.cloneAnnotation(an));
                }
                anyVis = true;
            }
            if (srcOrig.invisibleParameterAnnotations != null && oi < srcOrig.invisibleParameterAnnotations.length
                    && srcOrig.invisibleParameterAnnotations[oi] != null && !srcOrig.invisibleParameterAnnotations[oi].isEmpty()) {
                invis[bi] = new ArrayList<>();
                for (AnnotationNode an : srcOrig.invisibleParameterAnnotations[oi]) {
                    invis[bi].add(AdaptModels.cloneAnnotation(an));
                }
                anyInvis = true;
            }
        }
        if (anyVis) {
            dstBridge.visibleParameterAnnotations = vis;
            dstBridge.visibleAnnotableParameterCount = n;
        }
        if (anyInvis) {
            dstBridge.invisibleParameterAnnotations = invis;
            dstBridge.invisibleAnnotableParameterCount = n;
        }
    }

    public static void emitLoad(InsnList insns, Type type, int slot) {
        insns.add(new VarInsnNode(type.getOpcode(Opcodes.ILOAD), slot));
    }

    public static void emitDefaultValue(InsnList insns, Type type) {
        switch (type.getSort()) {
            case Type.BOOLEAN, Type.BYTE, Type.CHAR, Type.SHORT, Type.INT -> insns.add(new InsnNode(Opcodes.ICONST_0));
            case Type.LONG -> insns.add(new InsnNode(Opcodes.LCONST_0));
            case Type.FLOAT -> insns.add(new InsnNode(Opcodes.FCONST_0));
            case Type.DOUBLE -> insns.add(new InsnNode(Opcodes.DCONST_0));
            default -> insns.add(new InsnNode(Opcodes.ACONST_NULL));
        }
    }

    public static void emitIntConst(InsnList insns, int val) {
        if (val >= -1 && val <= 5) {
            insns.add(new InsnNode(Opcodes.ICONST_0 + val));
        } else if (val >= Byte.MIN_VALUE && val <= Byte.MAX_VALUE) {
            insns.add(new IntInsnNode(Opcodes.BIPUSH, val));
        } else if (val >= Short.MIN_VALUE && val <= Short.MAX_VALUE) {
            insns.add(new IntInsnNode(Opcodes.SIPUSH, val));
        } else {
            insns.add(new LdcInsnNode(val));
        }
    }

    public static void emitBoxIfPrimitive(InsnList insns, Type type) {
        switch (type.getSort()) {
            case Type.BOOLEAN -> insns.add(new MethodInsnNode(Opcodes.INVOKESTATIC, "java/lang/Boolean", "valueOf", "(Z)Ljava/lang/Boolean;", false));
            case Type.BYTE -> insns.add(new MethodInsnNode(Opcodes.INVOKESTATIC, "java/lang/Byte", "valueOf", "(B)Ljava/lang/Byte;", false));
            case Type.CHAR -> insns.add(new MethodInsnNode(Opcodes.INVOKESTATIC, "java/lang/Character", "valueOf", "(C)Ljava/lang/Character;", false));
            case Type.SHORT -> insns.add(new MethodInsnNode(Opcodes.INVOKESTATIC, "java/lang/Short", "valueOf", "(S)Ljava/lang/Short;", false));
            case Type.INT -> insns.add(new MethodInsnNode(Opcodes.INVOKESTATIC, "java/lang/Integer", "valueOf", "(I)Ljava/lang/Integer;", false));
            case Type.LONG -> insns.add(new MethodInsnNode(Opcodes.INVOKESTATIC, "java/lang/Long", "valueOf", "(J)Ljava/lang/Long;", false));
            case Type.FLOAT -> insns.add(new MethodInsnNode(Opcodes.INVOKESTATIC, "java/lang/Float", "valueOf", "(F)Ljava/lang/Float;", false));
            case Type.DOUBLE -> insns.add(new MethodInsnNode(Opcodes.INVOKESTATIC, "java/lang/Double", "valueOf", "(D)Ljava/lang/Double;", false));
            default -> { /* already reference */ }
        }
    }

    public static void emitClonePureProducer(InsnList insns, AbstractInsnNode src) {
        if (src instanceof InsnNode i) {
            insns.add(new InsnNode(i.getOpcode()));
        } else if (src instanceof IntInsnNode i) {
            insns.add(new IntInsnNode(i.getOpcode(), i.operand));
        } else if (src instanceof LdcInsnNode l) {
            insns.add(new LdcInsnNode(l.cst));
        } else if (src instanceof FieldInsnNode f) {
            insns.add(new FieldInsnNode(f.getOpcode(), f.owner, f.name, f.desc));
        } else {
            throw new IllegalArgumentException("Not a pure constant/GETSTATIC producer: " + src);
        }
    }

    public static void emitReturn(InsnList insns, Type retType) {
        if (retType.getSort() == Type.VOID) {
            insns.add(new InsnNode(Opcodes.RETURN));
        } else {
            insns.add(new InsnNode(retType.getOpcode(Opcodes.IRETURN)));
        }
    }

    public static void emitCallHelper(InsnList insns, ClassNode mixinCn, MethodNode helper) {
        boolean isStatic = (helper.access & Opcodes.ACC_STATIC) != 0;
        boolean isItf = (mixinCn.access & Opcodes.ACC_INTERFACE) != 0;
        int op = isStatic ? Opcodes.INVOKESTATIC : Opcodes.INVOKESPECIAL;
        insns.add(new MethodInsnNode(op, mixinCn.name, helper.name, helper.desc, isItf));
    }

    /**
     * Injects a branch-free 2-instruction execution counter hook at the very entry of an adapted
     * handler method (before any original LabelNode so StackMapTable frames remain untouched).
     */
    public static void injectExecutionTraceHook(MethodNode handlerMn, String traceId) {
        if (handlerMn.instructions == null) return;
        InsnList prefix = new InsnList();
        prefix.add(new LabelNode());
        prefix.add(new LdcInsnNode(traceId));
        prefix.add(new MethodInsnNode(
                Opcodes.INVOKESTATIC,
                "io/github/lijiahua1024/rotcennoc/kernel/adapt/ArtynisAdaptRuntime",
                "recordExecution",
                "(Ljava/lang/String;)V",
                false
        ));
        handlerMn.instructions.insert(prefix);
        handlerMn.maxStack = Math.max(handlerMn.maxStack, 2);
    }

    /**
     * Resolves all method/at/slice target references on an injector annotation into Intermediary
     * and sets {@code remap = false} uniformly so Sponge Mixin will not re-query the refmap.
     */
    public static void resolveAllToIntermediaryAndDisableRemap(
            AnnotationNode ann,
            AdaptModels.Refmap refmap,
            String mixinInternal,
            boolean origDefaultRemap
    ) {
        Boolean ar = (Boolean) AdaptModels.getAnnValue(ann, "remap");
        boolean doRemap = ar != null ? ar : origDefaultRemap;

        Object mObj = AdaptModels.getAnnValue(ann, "method");
        if (mObj instanceof String s) {
            AdaptModels.setAnnValue(ann, "method", doRemap ? refmap.remap(mixinInternal, s) : s);
        } else if (mObj instanceof List<?> list) {
            List<String> resolved = new ArrayList<>(list.size());
            for (Object o : list) {
                String s = String.valueOf(o);
                resolved.add(doRemap ? refmap.remap(mixinInternal, s) : s);
            }
            AdaptModels.setAnnValue(ann, "method", resolved);
        }

        Object atObj = AdaptModels.getAnnValue(ann, "at");
        if (atObj instanceof AnnotationNode aan) {
            resolveAtToIntermediary(aan, refmap, mixinInternal, doRemap);
        } else if (atObj instanceof List<?> list) {
            for (Object o : list) {
                if (o instanceof AnnotationNode aan) resolveAtToIntermediary(aan, refmap, mixinInternal, doRemap);
            }
        }

        Object sliceObj = AdaptModels.getAnnValue(ann, "slice");
        if (sliceObj instanceof AnnotationNode san) {
            resolveSliceToIntermediary(san, refmap, mixinInternal, doRemap);
        } else if (sliceObj instanceof List<?> list) {
            for (Object o : list) {
                if (o instanceof AnnotationNode san) resolveSliceToIntermediary(san, refmap, mixinInternal, doRemap);
            }
        }

        AdaptModels.setAnnValue(ann, "remap", Boolean.FALSE);
    }

    public static void resolveAtToIntermediary(
            AnnotationNode aan,
            AdaptModels.Refmap refmap,
            String mixinInternal,
            boolean parentRemap
    ) {
        Boolean ar = (Boolean) AdaptModels.getAnnValue(aan, "remap");
        boolean doRemap = ar != null ? ar : parentRemap;
        String rawTarget = (String) AdaptModels.getAnnValue(aan, "target");
        if (rawTarget != null && doRemap) {
            AdaptModels.setAnnValue(aan, "target", refmap.remap(mixinInternal, rawTarget));
        }
        Object argsObj = AdaptModels.getAnnValue(aan, "args");
        if (argsObj instanceof List<?> list && doRemap) {
            List<String> out = new ArrayList<>(list.size());
            for (Object o : list) {
                String s = String.valueOf(o);
                if (s.startsWith("class=")) out.add("class=" + refmap.remap(mixinInternal, s.substring(6)));
                else out.add(s);
            }
            AdaptModels.setAnnValue(aan, "args", out);
        }
        AdaptModels.setAnnValue(aan, "remap", Boolean.FALSE);
    }

    private static void resolveSliceToIntermediary(
            AnnotationNode san,
            AdaptModels.Refmap refmap,
            String mixinInternal,
            boolean parentRemap
    ) {
        AnnotationNode from = (AnnotationNode) AdaptModels.getAnnValue(san, "from");
        if (from != null) resolveAtToIntermediary(from, refmap, mixinInternal, parentRemap);
        AnnotationNode to = (AnnotationNode) AdaptModels.getAnnValue(san, "to");
        if (to != null) resolveAtToIntermediary(to, refmap, mixinInternal, parentRemap);
    }
}
