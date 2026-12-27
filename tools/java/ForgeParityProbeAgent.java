import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;

import java.io.InputStream;
import java.lang.instrument.ClassFileTransformer;
import java.lang.instrument.Instrumentation;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.ProtectionDomain;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.jar.JarFile;

/**
 * Non-invasive JPMS-compatible Java agent for Task 05 Criterion 4.
 * Works identically on Real Forge 47.4.32 (ModLauncher / BootstrapLauncher JPMS named modules),
 * Fabric + Forge (KnotClassLoader), and Vanilla Fabric (KnotClassLoader).
 */
public final class ForgeParityProbeAgent {
    private static final String RUNTIME_INTERNAL = "artynis/parity/ForgeParityProbeRuntime";

    public static void premain(String agentArgs, Instrumentation inst) throws Exception {
        String runtimeJar = System.getProperty("artynis.parity.runtimeJar", "");
        String outPath = System.getProperty("artynis.parity.out", "");
        String mapPath = System.getProperty("artynis.parity.map", "");
        String mode = System.getProperty("artynis.parity.mode", "forge");
        String side = System.getProperty("artynis.parity.side", "server");
        boolean exitClient = Boolean.getBoolean("artynis.parity.exitOnClientComplete");

        if (runtimeJar.isBlank() || outPath.isBlank()) {
            System.err.println("[ForgeParityProbeAgent] Missing runtimeJar or outPath; agent inactive");
            return;
        }

        inst.appendToBootstrapClassLoaderSearch(new JarFile(runtimeJar));
        Class<?> rtClass = Class.forName("artynis.parity.ForgeParityProbeRuntime", true, null);
        Module bootstrapUnnamed = rtClass.getModule();
        rtClass.getMethod("init", String.class, String.class, String.class, String.class, boolean.class)
                .invoke(null, outPath, mapPath, mode, side, exitClient);

        Properties map = new Properties();
        if (!mapPath.isBlank()) {
            try (InputStream in = Files.newInputStream(Path.of(mapPath))) {
                map.load(in);
            }
        }

        String birInternal = map.getProperty("cls.BuiltInRegistries", "net.minecraft.core.registries.BuiltInRegistries").replace('.', '/');
        String birFreezeMethod = map.getProperty("m.BuiltInRegistries.freeze", "freeze");
        String srvInternal = map.getProperty("cls.MinecraftServer", "net.minecraft.server.MinecraftServer").replace('.', '/');
        String srvLoadLevelMethod = map.getProperty("m.MinecraftServer.loadLevel", "loadLevel");

        inst.addTransformer(new ClassFileTransformer() {
            @Override
            public byte[] transform(
                    Module module,
                    ClassLoader loader,
                    String className,
                    Class<?> classBeingRedefined,
                    ProtectionDomain protectionDomain,
                    byte[] classfileBuffer
            ) {
                if (className == null || classfileBuffer == null) {
                    return null;
                }
                try {
                    if ("net/minecraftforge/registries/RegistryManager".equals(className)) {
                        ensureReadAndOpen(inst, module, bootstrapUnnamed, "net.minecraftforge.registries");
                        return null;
                    }
                    if ("net/minecraftforge/eventbus/EventBus".equals(className)) {
                        ensureReadAndOpen(inst, module, bootstrapUnnamed, "net.minecraftforge.eventbus");
                        return instrumentEventBus(classfileBuffer);
                    }
                    if ("net/minecraftforge/client/loading/ClientModLoader".equals(className)) {
                        ensureReadAndOpen(inst, module, bootstrapUnnamed, "net.minecraftforge.client.loading");
                        return instrumentClientModLoader(classfileBuffer);
                    }
                    if (birInternal.equals(className)) {
                        String pkg = packageOf(birInternal);
                        ensureReadAndOpen(inst, module, bootstrapUnnamed, pkg);
                        return instrumentBuiltInRegistries(classfileBuffer, birInternal, birFreezeMethod);
                    }
                    if ("vanilla_fabric".equals(mode) && "server".equals(side) && srvInternal.equals(className)) {
                        String pkg = packageOf(srvInternal);
                        ensureReadAndOpen(inst, module, bootstrapUnnamed, pkg);
                        return instrumentServerLoadLevel(classfileBuffer, srvLoadLevelMethod);
                    }
                } catch (Throwable t) {
                    System.err.println("[ForgeParityProbeAgent] Transform failed for " + className + ": " + t);
                    t.printStackTrace(System.err);
                }
                return null;
            }
        }, false);
    }

    private static String packageOf(String internalName) {
        int idx = internalName.lastIndexOf('/');
        return idx > 0 ? internalName.substring(0, idx).replace('/', '.') : "";
    }

    private static void ensureReadAndOpen(
            Instrumentation inst,
            Module module,
            Module bootstrapUnnamed,
            String pkgToOpen
    ) {
        if (module == null || !module.isNamed()) {
            return;
        }
        Map<String, Set<Module>> opens = (pkgToOpen != null && !pkgToOpen.isEmpty() && module.getPackages().contains(pkgToOpen))
                ? Map.of(pkgToOpen, Set.of(bootstrapUnnamed))
                : Map.of();
        inst.redefineModule(
                module,
                Set.of(bootstrapUnnamed),
                Map.of(),
                opens,
                Set.of(),
                Map.<Class<?>, List<Class<?>>>of()
        );
    }

    private static byte[] instrumentEventBus(byte[] bytes) {
        ClassReader cr = new ClassReader(bytes);
        ClassWriter cw = new ClassWriter(cr, ClassWriter.COMPUTE_MAXS);
        ClassVisitor cv = new ClassVisitor(Opcodes.ASM9, cw) {
            @Override
            public MethodVisitor visitMethod(int access, String name, String descriptor, String signature, String[] exceptions) {
                MethodVisitor mv = super.visitMethod(access, name, descriptor, signature, exceptions);
                if ("post".equals(name)
                        && "(Lnet/minecraftforge/eventbus/api/Event;Lnet/minecraftforge/eventbus/api/IEventBusInvokeDispatcher;)Z".equals(descriptor)) {
                    return new MethodVisitor(Opcodes.ASM9, mv) {
                        @Override
                        public void visitCode() {
                            super.visitCode();
                            super.visitVarInsn(Opcodes.ALOAD, 0);
                            super.visitVarInsn(Opcodes.ALOAD, 1);
                            super.visitMethodInsn(
                                    Opcodes.INVOKESTATIC,
                                    RUNTIME_INTERNAL,
                                    "onEventBusPost",
                                    "(Ljava/lang/Object;Ljava/lang/Object;)V",
                                    false
                            );
                        }
                    };
                }
                return mv;
            }
        };
        cr.accept(cv, 0);
        return cw.toByteArray();
    }

    private static byte[] instrumentClientModLoader(byte[] bytes) {
        ClassReader cr = new ClassReader(bytes);
        ClassWriter cw = new ClassWriter(cr, ClassWriter.COMPUTE_MAXS);
        ClassVisitor cv = new ClassVisitor(Opcodes.ASM9, cw) {
            @Override
            public MethodVisitor visitMethod(int access, String name, String descriptor, String signature, String[] exceptions) {
                MethodVisitor mv = super.visitMethod(access, name, descriptor, signature, exceptions);
                if ("completeModLoading".equals(name) && "()Z".equals(descriptor)) {
                    return new MethodVisitor(Opcodes.ASM9, mv) {
                        @Override
                        public void visitInsn(int opcode) {
                            if (opcode == Opcodes.IRETURN) {
                                // Stack top is boolean (I). Duplicate, push ClientModLoader.class, SWAP -> (Class, Z)
                                super.visitInsn(Opcodes.DUP);
                                super.visitLdcInsn(Type.getObjectType("net/minecraftforge/client/loading/ClientModLoader"));
                                super.visitInsn(Opcodes.SWAP);
                                super.visitMethodInsn(
                                        Opcodes.INVOKESTATIC,
                                        RUNTIME_INTERNAL,
                                        "onClientModLoadingComplete",
                                        "(Ljava/lang/Class;Z)V",
                                        false
                                );
                            }
                            super.visitInsn(opcode);
                        }
                    };
                }
                return mv;
            }
        };
        cr.accept(cv, 0);
        return cw.toByteArray();
    }

    private static byte[] instrumentBuiltInRegistries(byte[] bytes, String birInternal, String freezeMethodName) {
        ClassReader cr = new ClassReader(bytes);
        ClassWriter cw = new ClassWriter(cr, ClassWriter.COMPUTE_MAXS);
        ClassVisitor cv = new ClassVisitor(Opcodes.ASM9, cw) {
            @Override
            public MethodVisitor visitMethod(int access, String name, String descriptor, String signature, String[] exceptions) {
                MethodVisitor mv = super.visitMethod(access, name, descriptor, signature, exceptions);
                if (freezeMethodName.equals(name) && "()V".equals(descriptor)) {
                    return new MethodVisitor(Opcodes.ASM9, mv) {
                        @Override
                        public void visitInsn(int opcode) {
                            if (opcode == Opcodes.RETURN) {
                                super.visitLdcInsn(Type.getObjectType(birInternal));
                                super.visitMethodInsn(
                                        Opcodes.INVOKESTATIC,
                                        RUNTIME_INTERNAL,
                                        "onBuiltInRegistriesFreeze",
                                        "(Ljava/lang/Class;)V",
                                        false
                                );
                            }
                            super.visitInsn(opcode);
                        }
                    };
                }
                return mv;
            }
        };
        cr.accept(cv, 0);
        return cw.toByteArray();
    }

    private static byte[] instrumentServerLoadLevel(byte[] bytes, String loadLevelMethodName) {
        ClassReader cr = new ClassReader(bytes);
        ClassWriter cw = new ClassWriter(cr, ClassWriter.COMPUTE_MAXS);
        ClassVisitor cv = new ClassVisitor(Opcodes.ASM9, cw) {
            @Override
            public MethodVisitor visitMethod(int access, String name, String descriptor, String signature, String[] exceptions) {
                MethodVisitor mv = super.visitMethod(access, name, descriptor, signature, exceptions);
                if (loadLevelMethodName.equals(name) && "()V".equals(descriptor)) {
                    return new MethodVisitor(Opcodes.ASM9, mv) {
                        @Override
                        public void visitInsn(int opcode) {
                            if (opcode == Opcodes.RETURN) {
                                super.visitVarInsn(Opcodes.ALOAD, 0);
                                super.visitMethodInsn(
                                        Opcodes.INVOKESTATIC,
                                        RUNTIME_INTERNAL,
                                        "onServerLoadLevelComplete",
                                        "(Ljava/lang/Object;)V",
                                        false
                                );
                            }
                            super.visitInsn(opcode);
                        }
                    };
                }
                return mv;
            }
        };
        cr.accept(cv, 0);
        return cw.toByteArray();
    }
}
