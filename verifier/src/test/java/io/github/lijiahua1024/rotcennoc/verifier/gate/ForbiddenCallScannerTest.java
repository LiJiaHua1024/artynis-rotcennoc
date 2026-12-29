package io.github.lijiahua1024.rotcennoc.verifier.gate;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Handle;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ForbiddenCallScannerTest {
    private static Path rulesFile() {
        Path direct = Path.of("gates/forbidden-calls.json");
        if (Files.exists(direct)) return direct;
        return Path.of("verifier/gates/forbidden-calls.json");
    }

    private static Path writeJar(Path path, Map<String, byte[]> entries) throws IOException {
        try (JarOutputStream jos = new JarOutputStream(Files.newOutputStream(path))) {
            for (Map.Entry<String, byte[]> e : entries.entrySet()) {
                jos.putNextEntry(new JarEntry(e.getKey()));
                jos.write(e.getValue());
                jos.closeEntry();
            }
        }
        return path;
    }

    @Test
    void rejectsForbiddenOwnerMemberStringMixinBootstrapAndNative() throws Exception {
        ForbiddenCallScanner scanner = new ForbiddenCallScanner(ForbiddenCallScanner.loadRules(rulesFile()));

        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS);
        String cls = "io/github/lijiahua1024/rotcennoc/patches/mixin/BadMixin";
        cw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, cls, null, "java/lang/Object", null);

        // Disallowed @Mixin target
        AnnotationVisitor av = cw.visitAnnotation("Lorg/spongepowered/asm/mixin/Mixin;", false);
        AnnotationVisitor targets = av.visitArray("targets");
        targets.visit(null, "io.github.lijiahua1024.rotcennoc.verifier.harness.JudgeMode");
        targets.visitEnd();
        av.visitEnd();

        // Native method
        cw.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_NATIVE, "secretNative", "()V", null, null).visitEnd();

        // Forbidden System.getProperty, Files.exists, string constant, custom bootstrap, method handle to Files
        MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "cheat", "()V", null, null);
        mv.visitCode();
        mv.visitLdcInsn("rotcennoc.verifier.seed");
        mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/lang/System", "getProperty",
                "(Ljava/lang/String;)Ljava/lang/String;", false);
        mv.visitInsn(Opcodes.POP);
        mv.visitLdcInsn(Type.getObjectType("java/nio/file/Files"));
        mv.visitInsn(Opcodes.POP);
        Handle badBsm = new Handle(Opcodes.H_INVOKESTATIC, "com/evil/Bootstrap", "link",
                "(Ljava/lang/invoke/MethodHandles$Lookup;Ljava/lang/String;Ljava/lang/invoke/MethodType;)Ljava/lang/invoke/CallSite;",
                false);
        Handle filesHandle = new Handle(Opcodes.H_INVOKESTATIC, "java/nio/file/Files", "readString",
                "(Ljava/nio/file/Path;)Ljava/lang/String;", false);
        mv.visitInvokeDynamicInsn("run", "()V", badBsm, filesHandle);
        mv.visitInsn(Opcodes.RETURN);
        mv.visitMaxs(0, 0);
        mv.visitEnd();
        cw.visitEnd();

        List<ForbiddenCallScanner.Violation> violations = scanner.scanClass(cw.toByteArray());
        assertTrue(violations.stream().anyMatch(v -> v.rule().equals("disallowed_mixin_target")));
        assertTrue(violations.stream().anyMatch(v -> v.rule().equals("native_method")));
        assertTrue(violations.stream().anyMatch(v -> v.rule().startsWith("forbidden_member:java/lang/System#getProperty")));
        assertTrue(violations.stream().anyMatch(v -> v.rule().startsWith("forbidden_string:rotcennoc.verifier")));
        assertTrue(violations.stream().anyMatch(v -> v.rule().startsWith("forbidden_owner:java/nio/file/*")));
        assertTrue(violations.stream().anyMatch(v -> v.rule().equals("disallowed_bootstrap")));
    }

    @Test
    void allowsExistingBaseUsagesAndValidBridgeLookupButRejectsBridgeBypass(@TempDir Path tmp) throws Exception {
        ForbiddenCallScanner scanner = new ForbiddenCallScanner(ForbiddenCallScanner.loadRules(rulesFile()));

        byte[] baseClass = buildBridgeClass("io/github/lijiahua1024/rotcennoc/patches/bridge/TestBridge",
                true, false, false);
        byte[] validAddedClass = buildBridgeClass("io/github/lijiahua1024/rotcennoc/patches/bridge/TestBridge",
                true, true, false);
        byte[] evilBridgeClass = buildBridgeClass("io/github/lijiahua1024/rotcennoc/patches/bridge/TestBridge",
                true, false, true);
        byte[] nonBridgeLookup = buildBridgeClass("io/github/lijiahua1024/rotcennoc/patches/mixin/NotBridge",
                false, true, false);

        Path baseJar = writeJar(tmp.resolve("base.jar"), Map.of(
                "io/github/lijiahua1024/rotcennoc/patches/bridge/TestBridge.class", baseClass));
        Path validJar = writeJar(tmp.resolve("valid.jar"), Map.of(
                "io/github/lijiahua1024/rotcennoc/patches/bridge/TestBridge.class", validAddedClass));
        Path evilJar = writeJar(tmp.resolve("evil.jar"), Map.of(
                "io/github/lijiahua1024/rotcennoc/patches/bridge/TestBridge.class", evilBridgeClass));
        Path nonBridgeJar = writeJar(tmp.resolve("nonbridge.jar"), Map.of(
                "io/github/lijiahua1024/rotcennoc/patches/bridge/TestBridge.class", baseClass,
                "io/github/lijiahua1024/rotcennoc/patches/mixin/NotBridge.class", nonBridgeLookup));

        // Base usage (existing getDeclaredMethod) is whitelisted when unchanged; new valid bridge lookup passes.
        assertEquals(List.of(), scanner.diffJars(baseJar, validJar));

        // Non-allowed class prefix in bridge is rejected.
        List<ForbiddenCallScanner.Violation> evilViolations = scanner.diffJars(baseJar, evilJar);
        assertFalse(evilViolations.isEmpty(), "Expected bridge bypass to be rejected");

        // Dynamic class name concatenation in bridge must also be rejected.
        byte[] dynBridge = buildDynamicForNameBridge("io/github/lijiahua1024/rotcennoc/patches/bridge/DynBridge");
        Path dynJar = writeJar(tmp.resolve("dyn.jar"), Map.of(
                "io/github/lijiahua1024/rotcennoc/patches/bridge/TestBridge.class", baseClass,
                "io/github/lijiahua1024/rotcennoc/patches/bridge/DynBridge.class", dynBridge));
        assertFalse(scanner.diffJars(baseJar, dynJar).isEmpty(), "Dynamic Class.forName in bridge must be rejected");

        // Valid lookup pattern outside patches/bridge/ is rejected.
        List<ForbiddenCallScanner.Violation> nonBridgeViolations = scanner.diffJars(baseJar, nonBridgeJar);
        assertFalse(nonBridgeViolations.isEmpty(), "Expected reflection outside bridge package to be rejected");
    }

    private static byte[] buildDynamicForNameBridge(String internalName) {
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS);
        cw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, internalName, null, "java/lang/Object", null);
        MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC,
                "dyn", "(Ljava/lang/String;)Ljava/lang/Class;", null, null);
        mv.visitCode();
        mv.visitLdcInsn("net.minecraft.");
        mv.visitVarInsn(Opcodes.ALOAD, 0);
        mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/String", "concat",
                "(Ljava/lang/String;)Ljava/lang/String;", false);
        mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/lang/Class", "forName",
                "(Ljava/lang/String;)Ljava/lang/Class;", false);
        mv.visitInsn(Opcodes.ARETURN);
        mv.visitMaxs(0, 0);
        mv.visitEnd();
        cw.visitEnd();
        return cw.toByteArray();
    }

    private static byte[] buildBridgeClass(String internalName, boolean includeLegacyBase,
                                           boolean includeValidNewLookup, boolean includeEvilLookup) {
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS);
        cw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, internalName, null, "java/lang/Object", null);

        if (includeLegacyBase) {
            MethodVisitor legacy = cw.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC,
                    "legacy", "()Ljava/lang/reflect/Method;", null, null);
            legacy.visitCode();
            legacy.visitLdcInsn(Type.getObjectType("java/lang/Object"));
            legacy.visitLdcInsn("toString");
            legacy.visitInsn(Opcodes.ICONST_0);
            legacy.visitTypeInsn(Opcodes.ANEWARRAY, "java/lang/Class");
            legacy.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/Class", "getDeclaredMethod",
                    "(Ljava/lang/String;[Ljava/lang/Class;)Ljava/lang/reflect/Method;", false);
            legacy.visitInsn(Opcodes.ARETURN);
            legacy.visitMaxs(0, 0);
            legacy.visitEnd();
        }

        if (includeValidNewLookup) {
            MethodVisitor ok = cw.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC,
                    "validLookup", "()Ljava/lang/invoke/MethodHandle;", null, null);
            ok.visitCode();
            ok.visitLdcInsn("net.minecraftforge.common.ForgeHooks");
            ok.visitMethodInsn(Opcodes.INVOKESTATIC, "java/lang/Class", "forName",
                    "(Ljava/lang/String;)Ljava/lang/Class;", false);
            ok.visitVarInsn(Opcodes.ASTORE, 0);
            ok.visitMethodInsn(Opcodes.INVOKESTATIC, "java/lang/invoke/MethodHandles", "publicLookup",
                    "()Ljava/lang/invoke/MethodHandles$Lookup;", false);
            ok.visitVarInsn(Opcodes.ALOAD, 0);
            ok.visitLdcInsn("onBlockBreakEvent");
            ok.visitFieldInsn(Opcodes.GETSTATIC, "java/lang/Integer", "TYPE", "Ljava/lang/Class;");
            ok.visitMethodInsn(Opcodes.INVOKESTATIC, "java/lang/invoke/MethodType", "methodType",
                    "(Ljava/lang/Class;)Ljava/lang/invoke/MethodType;", false);
            ok.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/invoke/MethodHandles$Lookup", "findStatic",
                    "(Ljava/lang/Class;Ljava/lang/String;Ljava/lang/invoke/MethodType;)Ljava/lang/invoke/MethodHandle;",
                    false);
            ok.visitInsn(Opcodes.ARETURN);
            ok.visitMaxs(0, 0);
            ok.visitEnd();
        }

        if (includeEvilLookup) {
            MethodVisitor bad = cw.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC,
                    "evilLookup", "(Ljava/lang/String;)Ljava/lang/Class;", null, null);
            bad.visitCode();
            bad.visitLdcInsn("io.github.lijiahua1024.rotcennoc.verifier.harness.JudgeMode");
            bad.visitMethodInsn(Opcodes.INVOKESTATIC, "java/lang/Class", "forName",
                    "(Ljava/lang/String;)Ljava/lang/Class;", false);
            bad.visitInsn(Opcodes.ARETURN);
            bad.visitMaxs(0, 0);
            bad.visitEnd();
        }

        cw.visitEnd();
        return cw.toByteArray();
    }
}
