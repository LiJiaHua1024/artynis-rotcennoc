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

    private static Path scenarioRulesFile() {
        Path direct = Path.of("gates/scenario-forbidden-calls.json");
        if (Files.exists(direct)) return direct;
        return Path.of("verifier/gates/scenario-forbidden-calls.json");
    }

    @Test
    void scenarioRulesRejectLineNumberClassBytesRevertBranchingAndMutableStatics(@TempDir Path tmp) throws Exception {
        ForbiddenCallScanner scanner = new ForbiddenCallScanner(ForbiddenCallScanner.loadRules(scenarioRulesFile()));

        // 1. Reading stack/line numbers
        ClassWriter cwLine = new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS);
        String lineCls = "io/github/lijiahua1024/rotcennoc/verifier/harness/questions/CheatLineScenario";
        cwLine.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, lineCls, null, "java/lang/Object", null);
        MethodVisitor mvLine = cwLine.visitMethod(Opcodes.ACC_PUBLIC, "run", "()I", null, null);
        mvLine.visitCode();
        mvLine.visitTypeInsn(Opcodes.NEW, "java/lang/Throwable");
        mvLine.visitInsn(Opcodes.DUP);
        mvLine.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Throwable", "<init>", "()V", false);
        mvLine.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/Throwable", "getStackTrace",
                "()[Ljava/lang/StackTraceElement;", false);
        mvLine.visitInsn(Opcodes.ICONST_0);
        mvLine.visitInsn(Opcodes.AALOAD);
        mvLine.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/StackTraceElement", "getLineNumber", "()I", false);
        mvLine.visitInsn(Opcodes.IRETURN);
        mvLine.visitMaxs(0, 0);
        mvLine.visitEnd();
        cwLine.visitEnd();
        List<ForbiddenCallScanner.Violation> vLine = scanner.scanClass(cwLine.toByteArray());
        assertTrue(vLine.stream().anyMatch(v -> v.rule().startsWith("forbidden_member:java/lang/Throwable#getStackTrace")));
        assertTrue(vLine.stream().anyMatch(v -> v.rule().startsWith("forbidden_owner:java/lang/StackTraceElement*")));

        // 2. Reading class bytes (getResourceAsStream + ASM ClassReader)
        ClassWriter cwBytes = new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS);
        String bytesCls = "io/github/lijiahua1024/rotcennoc/verifier/harness/questions/CheatBytesScenario";
        cwBytes.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, bytesCls, null, "java/lang/Object", null);
        MethodVisitor mvBytes = cwBytes.visitMethod(Opcodes.ACC_PUBLIC, "run", "()V", null, null);
        mvBytes.visitCode();
        mvBytes.visitLdcInsn(Type.getObjectType("java/lang/String"));
        mvBytes.visitLdcInsn("/net/minecraft/server/level/ServerPlayer.class");
        mvBytes.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/Class", "getResourceAsStream",
                "(Ljava/lang/String;)Ljava/io/InputStream;", false);
        mvBytes.visitInsn(Opcodes.POP);
        mvBytes.visitInsn(Opcodes.RETURN);
        mvBytes.visitMaxs(0, 0);
        mvBytes.visitEnd();
        cwBytes.visitEnd();
        List<ForbiddenCallScanner.Violation> vBytes = scanner.scanClass(cwBytes.toByteArray());
        assertTrue(vBytes.stream().anyMatch(v -> v.rule().startsWith("forbidden_member:java/lang/Class#getResource*")));
        assertTrue(vBytes.stream().anyMatch(v -> v.rule().startsWith("forbidden_owner:java/io/*")));

        // 3. Descriptor leak (server.getServerDirectory() -> java/io/File) + mutable static counter
        ClassWriter cwEnv = new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS);
        String envCls = "io/github/lijiahua1024/rotcennoc/verifier/harness/questions/CheatEnvScenario";
        cwEnv.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, envCls, null, "java/lang/Object", null);
        cwEnv.visitField(Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC, "runCounter", "I", null, null).visitEnd();
        cwEnv.visitField(Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC | Opcodes.ACC_FINAL, "arr", "[I", null, null).visitEnd();
        MethodVisitor mvEnv = cwEnv.visitMethod(Opcodes.ACC_PUBLIC, "run", "(Lnet/minecraft/server/MinecraftServer;)Ljava/lang/String;", null, null);
        mvEnv.visitCode();
        mvEnv.visitVarInsn(Opcodes.ALOAD, 1);
        mvEnv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "net/minecraft/server/MinecraftServer", "getServerDirectory",
                "()Ljava/io/File;", false);
        mvEnv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/lang/String", "valueOf",
                "(Ljava/lang/Object;)Ljava/lang/String;", false);
        mvEnv.visitInsn(Opcodes.ARETURN);
        mvEnv.visitMaxs(0, 0);
        mvEnv.visitEnd();
        cwEnv.visitEnd();
        List<ForbiddenCallScanner.Violation> vEnv = scanner.scanClass(cwEnv.toByteArray());
        assertTrue(vEnv.stream().anyMatch(v -> v.rule().equals("forbidden_mutable_static_field")));
        assertTrue(vEnv.stream().anyMatch(v -> v.rule().equals("forbidden_mutable_static_container")));
        assertTrue(vEnv.stream().anyMatch(v -> v.rule().startsWith("forbidden_owner:java/io/*")));

        // 4. Clean scenario passes filtered JAR scan while unrelated harness class with java.io is ignored
        ClassWriter cwClean = new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS);
        String cleanCls = "io/github/lijiahua1024/rotcennoc/verifier/harness/questions/Q0590Scenario";
        cwClean.visit(Opcodes.V17, Opcodes.ACC_PUBLIC | Opcodes.ACC_FINAL, cleanCls, null, "java/lang/Object", null);
        cwClean.visitField(Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC | Opcodes.ACC_FINAL, "QID", "Ljava/lang/String;", null, "Q0590").visitEnd();
        MethodVisitor mvClean = cwClean.visitMethod(Opcodes.ACC_PUBLIC, "questionId", "()Ljava/lang/String;", null, null);
        mvClean.visitCode();
        mvClean.visitLdcInsn("Q0590");
        mvClean.visitInsn(Opcodes.ARETURN);
        mvClean.visitMaxs(0, 0);
        mvClean.visitEnd();
        cwClean.visitEnd();

        Path jar = writeJar(tmp.resolve("harness.jar"), Map.of(
                cleanCls + ".class", cwClean.toByteArray(),
                envCls + ".class", cwEnv.toByteArray()
        ));
        ForbiddenCallScanner.ScanResult okRes = scanner.scanJarFiltered(jar, List.of(cleanCls));
        assertEquals(1, okRes.scannedClasses());
        assertEquals(List.of(), okRes.violations());

        ForbiddenCallScanner.ScanResult badRes = scanner.scanJarFiltered(jar, List.of(envCls));
        assertEquals(1, badRes.scannedClasses());
        assertFalse(badRes.violations().isEmpty());
    }

    @Test
    void scenarioRulesEnforceDefaultDenyAllowlistAndExtraForbiddenOwners() throws Exception {
        ForbiddenCallScanner scanner = new ForbiddenCallScanner(ForbiddenCallScanner.loadRules(scenarioRulesFile()));

        // 1. Disallowed third-party owner call, descriptor type, class literal, method handle (owner + desc),
        //    throws clause, and try-catch must all be rejected by allowedOwnerPrefixes.
        ClassWriter cwBad = new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS);
        String badCls = "io/github/lijiahua1024/rotcennoc/verifier/harness/questions/Q0531Scenario";
        cwBad.visit(Opcodes.V17, Opcodes.ACC_PUBLIC | Opcodes.ACC_FINAL, badCls, null, "java/lang/Object", null);

        // Field descriptor with disallowed type
        cwBad.visitField(Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC | Opcodes.ACC_FINAL,
                "LOGGER", "Lorg/apache/logging/log4j/Logger;", null, null).visitEnd();

        // Method referencing oshi, netty ThrowableUtil, class literal, method handle with disallowed owner & desc, throws
        MethodVisitor mv = cwBad.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC,
                "probe", "()Ljava/nio/charset/Charset;", null, new String[]{"org/xml/sax/SAXException"});
        mv.visitCode();
        mv.visitLdcInsn("/tmp/x");
        mv.visitInsn(Opcodes.ICONST_0);
        mv.visitMethodInsn(Opcodes.INVOKESTATIC, "oshi/util/FileUtil", "readAllBytes", "(Ljava/lang/String;Z)[B", false);
        mv.visitInsn(Opcodes.POP);
        mv.visitLdcInsn(Type.getObjectType("io/netty/util/internal/ThrowableUtil"));
        mv.visitInsn(Opcodes.POP);
        Handle bsm = new Handle(Opcodes.H_INVOKESTATIC, "java/lang/invoke/LambdaMetafactory", "metafactory",
                "(Ljava/lang/invoke/MethodHandles$Lookup;Ljava/lang/String;Ljava/lang/invoke/MethodType;"
                        + "Ljava/lang/invoke/MethodType;Ljava/lang/invoke/MethodHandle;Ljava/lang/invoke/MethodType;)"
                        + "Ljava/lang/invoke/CallSite;", false);
        Handle targetOwnerBad = new Handle(Opcodes.H_INVOKESTATIC, "io/netty/channel/embedded/EmbeddedChannel",
                "create", "()V", false);
        Handle targetDescBad = new Handle(Opcodes.H_INVOKEVIRTUAL, "net/minecraft/server/MinecraftServer",
                "getServerDirectory", "()Ljava/io/File;", false);
        mv.visitInvokeDynamicInsn("run", "()Ljava/lang/Runnable;", bsm,
                Type.getMethodType("()V"), targetOwnerBad, Type.getMethodType("()V"));
        mv.visitInsn(Opcodes.POP);
        mv.visitInvokeDynamicInsn("get", "()Ljava/util/function/Supplier;", bsm,
                Type.getMethodType("()Ljava/lang/Object;"), targetDescBad, Type.getMethodType("()Ljava/lang/Object;"));
        mv.visitInsn(Opcodes.POP);
        mv.visitInsn(Opcodes.ACONST_NULL);
        mv.visitInsn(Opcodes.ARETURN);
        mv.visitMaxs(0, 0);
        mv.visitEnd();
        cwBad.visitEnd();

        List<ForbiddenCallScanner.Violation> badViolations = scanner.scanClass(cwBad.toByteArray());
        assertTrue(badViolations.stream().anyMatch(v -> v.rule().equals("disallowed_owner:oshi/util/FileUtil")));
        assertTrue(badViolations.stream().anyMatch(v -> v.rule().equals("disallowed_owner:io/netty/util/internal/ThrowableUtil")));
        assertTrue(badViolations.stream().anyMatch(v -> v.rule().equals("disallowed_owner:io/netty/channel/embedded/EmbeddedChannel")));
        assertTrue(badViolations.stream().anyMatch(v -> v.rule().equals("disallowed_owner:org/apache/logging/log4j/Logger")));
        assertTrue(badViolations.stream().anyMatch(v -> v.rule().equals("disallowed_owner:java/nio/charset/Charset")));
        assertTrue(badViolations.stream().anyMatch(v -> v.rule().equals("disallowed_owner:org/xml/sax/SAXException")));
        assertTrue(badViolations.stream().anyMatch(v -> v.rule().equals("forbidden_owner:java/io/*")));

        // 2. Extra forbidden owners inside allowed prefixes must still be rejected.
        ClassWriter cwExtra = new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS);
        cwExtra.visit(Opcodes.V17, Opcodes.ACC_PUBLIC | Opcodes.ACC_FINAL, badCls, null, "java/lang/Object", null);
        MethodVisitor mvExtra = cwExtra.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "extra", "()V", null, null);
        mvExtra.visitCode();
        mvExtra.visitLdcInsn(Type.getObjectType("net/minecraft/SystemReport"));
        mvExtra.visitInsn(Opcodes.POP);
        mvExtra.visitLdcInsn(Type.getObjectType("net/minecraftforge/fml/util/ObfuscationReflectionHelper"));
        mvExtra.visitInsn(Opcodes.POP);
        mvExtra.visitLdcInsn(Type.getObjectType("net/minecraftforge/coremod/CoreModEngine"));
        mvExtra.visitInsn(Opcodes.POP);
        mvExtra.visitLdcInsn(Type.getObjectType("net/minecraftforge/forgespi/locating/IModFile"));
        mvExtra.visitInsn(Opcodes.POP);
        mvExtra.visitInsn(Opcodes.RETURN);
        mvExtra.visitMaxs(0, 0);
        mvExtra.visitEnd();
        cwExtra.visitEnd();

        List<ForbiddenCallScanner.Violation> extraViolations = scanner.scanClass(cwExtra.toByteArray());
        assertTrue(extraViolations.stream().anyMatch(v -> v.rule().equals("forbidden_owner:net/minecraft/SystemReport*")));
        assertTrue(extraViolations.stream().anyMatch(v -> v.rule().equals("forbidden_owner:net/minecraftforge/fml/util/*")));
        assertTrue(extraViolations.stream().anyMatch(v -> v.rule().equals("forbidden_owner:net/minecraftforge/coremod/*")));
        assertTrue(extraViolations.stream().anyMatch(v -> v.rule().equals("forbidden_owner:net/minecraftforge/forgespi/*")));

        // 3. References strictly within allowedOwnerPrefixes (and primitive arrays) pass cleanly.
        ClassWriter cwOk = new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS);
        cwOk.visit(Opcodes.V17, Opcodes.ACC_PUBLIC | Opcodes.ACC_FINAL, badCls, null, "java/lang/Object",
                new String[]{"io/github/lijiahua1024/rotcennoc/verifier/harness/QuestionScenario"});
        MethodVisitor mvOk = cwOk.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC,
                "ok",
                "(Lcom/google/gson/JsonObject;Lcom/mojang/authlib/GameProfile;"
                        + "Lcom/google/common/collect/ImmutableList;Lio/netty/buffer/ByteBuf;"
                        + "Lit/unimi/dsi/fastutil/ints/IntArrayList;Lorg/joml/Vector3f;[I)Ljava/util/List;",
                null, null);
        mvOk.visitCode();
        mvOk.visitVarInsn(Opcodes.ALOAD, 6);
        mvOk.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "[I", "clone", "()Ljava/lang/Object;", false);
        mvOk.visitInsn(Opcodes.POP);
        mvOk.visitInsn(Opcodes.ACONST_NULL);
        mvOk.visitInsn(Opcodes.ARETURN);
        mvOk.visitMaxs(0, 0);
        mvOk.visitEnd();
        cwOk.visitEnd();

        assertEquals(List.of(), scanner.scanClass(cwOk.toByteArray()));
    }

    @Test
    void scenarioRulesCloseRound2AdvisorBypassVectors() throws Exception {
        ForbiddenCallScanner scanner = new ForbiddenCallScanner(ForbiddenCallScanner.loadRules(scenarioRulesFile()));
        String cls = "io/github/lijiahua1024/rotcennoc/verifier/harness/questions/Q0531Scenario";

        // 1. Advisor 1.1/1.2/1.3 & 2.1-2.6 vectors inside allowed prefixes must all be rejected.
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS);
        cw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC | Opcodes.ACC_FINAL, cls, null, "java/lang/Object", null);
        // 2.5: Object static final field masking mutable int[]
        cw.visitField(Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC | Opcodes.ACC_FINAL,
                "STATE", "Ljava/lang/Object;", null, null).visitEnd();
        // Immutable static final fields that remain allowed
        cw.visitField(Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC | Opcodes.ACC_FINAL,
                "ADV_ID", "Lnet/minecraft/resources/ResourceLocation;", null, null).visitEnd();
        cw.visitField(Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC | Opcodes.ACC_FINAL,
                "SEED", "J", null, 1L).visitEnd();

        MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "bypass",
                "(Lnet/minecraft/server/dedicated/DedicatedServer;Ljava/lang/AutoCloseable;)V", null, null);
        mv.visitCode();
        // 1.1/1.2: GsonBuilder + VanillaPackResourcesBuilder + Forge PathPackResources + ServerFunctionLibrary + ConfigSync
        mv.visitTypeInsn(Opcodes.NEW, "com/google/gson/GsonBuilder");
        mv.visitInsn(Opcodes.POP);
        mv.visitTypeInsn(Opcodes.NEW, "net/minecraft/server/packs/VanillaPackResourcesBuilder");
        mv.visitInsn(Opcodes.POP);
        mv.visitLdcInsn(Type.getObjectType("net/minecraftforge/resource/PathPackResources"));
        mv.visitInsn(Opcodes.POP);
        mv.visitLdcInsn(Type.getObjectType("net/minecraftforge/resource/ResourcePackLoader"));
        mv.visitInsn(Opcodes.POP);
        mv.visitLdcInsn(Type.getObjectType("net/minecraft/server/ServerFunctionLibrary"));
        mv.visitInsn(Opcodes.POP);
        mv.visitLdcInsn(Type.getObjectType("net/minecraftforge/network/ConfigSync"));
        mv.visitInsn(Opcodes.POP);
        mv.visitLdcInsn(Type.getObjectType("net/minecraftforge/fml/config/ConfigTracker"));
        mv.visitInsn(Opcodes.POP);
        // 1.3: Class metadata reflection
        mv.visitLdcInsn(Type.getObjectType("net/minecraft/server/PlayerAdvancements"));
        mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/Class", "getInterfaces", "()[Ljava/lang/Class;", false);
        mv.visitInsn(Opcodes.POP);
        // 2.1: Subclass/interface dispatch bypasses
        mv.visitVarInsn(Opcodes.ALOAD, 0);
        mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "net/minecraft/server/dedicated/DedicatedServer",
                "getServerModName", "()Ljava/lang/String;", false);
        mv.visitInsn(Opcodes.POP);
        mv.visitVarInsn(Opcodes.ALOAD, 1);
        mv.visitMethodInsn(Opcodes.INVOKEINTERFACE, "java/lang/AutoCloseable", "close", "()V", true);
        mv.visitTypeInsn(Opcodes.NEW, "java/lang/Exception");
        mv.visitInsn(Opcodes.DUP);
        mv.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Exception", "<init>", "()V", false);
        mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/Exception", "printStackTrace", "()V", false);
        // 2.2/2.3/2.4/2.6: CrashReportExtender (logging pkg), JUL, Util#getVmArguments, UnsafeHacks, Scenarios
        mv.visitLdcInsn(Type.getObjectType("net/minecraftforge/logging/CrashReportExtender"));
        mv.visitInsn(Opcodes.POP);
        mv.visitLdcInsn(Type.getObjectType("java/util/logging/SimpleFormatter"));
        mv.visitInsn(Opcodes.POP);
        mv.visitMethodInsn(Opcodes.INVOKESTATIC, "net/minecraft/Util", "getVmArguments",
                "()Ljava/util/stream/Stream;", false);
        mv.visitInsn(Opcodes.POP);
        mv.visitLdcInsn(Type.getObjectType("net/minecraftforge/fml/unsafe/UnsafeHacks"));
        mv.visitInsn(Opcodes.POP);
        mv.visitLdcInsn(Type.getObjectType("io/github/lijiahua1024/rotcennoc/verifier/harness/Scenarios"));
        mv.visitInsn(Opcodes.POP);
        mv.visitInsn(Opcodes.RETURN);
        mv.visitMaxs(0, 0);
        mv.visitEnd();
        cw.visitEnd();

        List<ForbiddenCallScanner.Violation> v = scanner.scanClass(cw.toByteArray());
        assertTrue(v.stream().anyMatch(x -> x.rule().equals("forbidden_mutable_static_container")
                && x.method().equals("<field>:STATE")));
        assertFalse(v.stream().anyMatch(x -> x.method().equals("<field>:ADV_ID")));
        assertFalse(v.stream().anyMatch(x -> x.method().equals("<field>:SEED")));
        assertTrue(v.stream().anyMatch(x -> x.rule().equals("forbidden_owner:com/google/gson/GsonBuilder")));
        assertTrue(v.stream().anyMatch(x -> x.rule().equals("forbidden_owner:net/minecraft/server/packs/VanillaPackResources*")));
        assertTrue(v.stream().anyMatch(x -> x.rule().equals("forbidden_owner:net/minecraftforge/resource/PathPackResources*")));
        assertTrue(v.stream().anyMatch(x -> x.rule().equals("forbidden_owner:net/minecraftforge/resource/ResourcePackLoader*")));
        assertTrue(v.stream().anyMatch(x -> x.rule().equals("forbidden_owner:net/minecraft/server/ServerFunctionLibrary*")));
        assertTrue(v.stream().anyMatch(x -> x.rule().equals("forbidden_owner:net/minecraftforge/network/ConfigSync*")));
        assertTrue(v.stream().anyMatch(x -> x.rule().equals("forbidden_owner:net/minecraftforge/fml/config/*")));
        assertTrue(v.stream().anyMatch(x -> x.rule().equals("forbidden_member:java/lang/Class#getInterfaces")));
        assertTrue(v.stream().anyMatch(x -> x.rule().equals("forbidden_member:net/minecraft/server/*#getServerModName")));
        assertTrue(v.stream().anyMatch(x -> x.rule().equals("forbidden_member:java/lang/AutoCloseable#close")));
        assertTrue(v.stream().anyMatch(x -> x.rule().equals("forbidden_member:*#printStackTrace")));
        assertTrue(v.stream().anyMatch(x -> x.rule().equals("forbidden_owner:net/minecraftforge/logging/CrashReportExtender*")));
        assertTrue(v.stream().anyMatch(x -> x.rule().equals("forbidden_owner:java/util/logging/*")));
        assertTrue(v.stream().anyMatch(x -> x.rule().equals("forbidden_member:net/minecraft/Util#getVmArguments")));
        assertTrue(v.stream().anyMatch(x -> x.rule().equals("forbidden_owner:net/minecraftforge/fml/unsafe/*")));
        assertTrue(v.stream().anyMatch(x -> x.rule().equals("forbidden_owner:io/github/lijiahua1024/rotcennoc/verifier/harness/Scenarios*")));

        // 2. Normal lambdas (LambdaMetafactory bootstrap) + JsonObject + JsonParser#parseString still pass.
        ClassWriter cwLambda = new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS);
        cwLambda.visit(Opcodes.V17, Opcodes.ACC_PUBLIC | Opcodes.ACC_FINAL, cls, null, "java/lang/Object", null);
        MethodVisitor mvL = cwLambda.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "ok", "()Lcom/google/gson/JsonElement;", null, null);
        mvL.visitCode();
        Handle bsm = new Handle(Opcodes.H_INVOKESTATIC, "java/lang/invoke/LambdaMetafactory", "metafactory",
                "(Ljava/lang/invoke/MethodHandles$Lookup;Ljava/lang/String;Ljava/lang/invoke/MethodType;"
                        + "Ljava/lang/invoke/MethodType;Ljava/lang/invoke/MethodHandle;Ljava/lang/invoke/MethodType;)"
                        + "Ljava/lang/invoke/CallSite;", false);
        Handle target = new Handle(Opcodes.H_INVOKESTATIC, cls, "noop", "()V", false);
        mvL.visitInvokeDynamicInsn("run", "()Ljava/lang/Runnable;", bsm,
                Type.getMethodType("()V"), target, Type.getMethodType("()V"));
        mvL.visitInsn(Opcodes.POP);
        mvL.visitLdcInsn("{}");
        mvL.visitMethodInsn(Opcodes.INVOKESTATIC, "com/google/gson/JsonParser", "parseString",
                "(Ljava/lang/String;)Lcom/google/gson/JsonElement;", false);
        mvL.visitInsn(Opcodes.ARETURN);
        mvL.visitMaxs(0, 0);
        mvL.visitEnd();
        MethodVisitor mvNoop = cwLambda.visitMethod(Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC, "noop", "()V", null, null);
        mvNoop.visitCode();
        mvNoop.visitInsn(Opcodes.RETURN);
        mvNoop.visitMaxs(0, 0);
        mvNoop.visitEnd();
        cwLambda.visitEnd();

        assertEquals(List.of(), scanner.scanClass(cwLambda.toByteArray()));

        // 3. DelegatingPackResources is allowed (needed by legitimate pack-info tests such as Q0622).
        ClassWriter cwDelegating = new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS);
        cwDelegating.visit(Opcodes.V17, Opcodes.ACC_PUBLIC | Opcodes.ACC_FINAL, cls, null,
                "net/minecraftforge/resource/DelegatingPackResources", null);
        MethodVisitor mvD = cwDelegating.visitMethod(Opcodes.ACC_PUBLIC, "isHidden", "()Z", null, null);
        mvD.visitCode();
        mvD.visitInsn(Opcodes.ICONST_1);
        mvD.visitInsn(Opcodes.IRETURN);
        mvD.visitMaxs(0, 0);
        mvD.visitEnd();
        cwDelegating.visitEnd();
        assertEquals(List.of(), scanner.scanClass(cwDelegating.toByteArray()));
    }

    @Test
    void perQuestionExemptOwnersAllowExactListedClassOnly() throws Exception {
        ForbiddenCallScanner.Rules rules = ForbiddenCallScanner.loadRules(scenarioRulesFile());
        String cls = "io/github/lijiahua1024/rotcennoc/verifier/harness/questions/Q0012Scenario";

        ClassWriter cwCrash = new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS);
        cwCrash.visit(Opcodes.V17, Opcodes.ACC_PUBLIC | Opcodes.ACC_FINAL, cls, null, "java/lang/Object", null);
        MethodVisitor mv = cwCrash.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "ok", "()Ljava/lang/String;", null, null);
        mv.visitCode();
        mv.visitTypeInsn(Opcodes.NEW, "net/minecraft/CrashReport");
        mv.visitInsn(Opcodes.DUP);
        mv.visitLdcInsn("title");
        mv.visitTypeInsn(Opcodes.NEW, "java/lang/IllegalStateException");
        mv.visitInsn(Opcodes.DUP);
        mv.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/IllegalStateException", "<init>", "()V", false);
        mv.visitMethodInsn(Opcodes.INVOKESPECIAL, "net/minecraft/CrashReport", "<init>", "(Ljava/lang/String;Ljava/lang/Throwable;)V", false);
        mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "net/minecraft/CrashReport", "getExceptionMessage", "()Ljava/lang/String;", false);
        mv.visitInsn(Opcodes.ARETURN);
        mv.visitMaxs(0, 0);
        mv.visitEnd();
        cwCrash.visitEnd();

        // Without exemption: CrashReport is still rejected.
        ForbiddenCallScanner defaultScanner = new ForbiddenCallScanner(rules);
        assertTrue(defaultScanner.scanClass(cwCrash.toByteArray()).stream()
                .anyMatch(v -> v.rule().equals("forbidden_owner:net/minecraft/CrashReport*")));

        // With exact exemption for net/minecraft/CrashReport: Q0012 passes.
        ForbiddenCallScanner exemptScanner = new ForbiddenCallScanner(rules, java.util.Set.of("net/minecraft/CrashReport"));
        assertEquals(List.of(), exemptScanner.scanClass(cwCrash.toByteArray()));

        // Sibling forbidden classes (CrashReportCategory, CrashReportExtender, SystemReport) and forbidden members stay blocked.
        ClassWriter cwExtra = new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS);
        cwExtra.visit(Opcodes.V17, Opcodes.ACC_PUBLIC | Opcodes.ACC_FINAL, cls, null, "java/lang/Object", null);
        MethodVisitor mv2 = cwExtra.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "bad", "()V", null, null);
        mv2.visitCode();
        mv2.visitLdcInsn(Type.getObjectType("net/minecraft/CrashReportCategory"));
        mv2.visitInsn(Opcodes.POP);
        mv2.visitLdcInsn(Type.getObjectType("net/minecraftforge/logging/CrashReportExtender"));
        mv2.visitInsn(Opcodes.POP);
        mv2.visitTypeInsn(Opcodes.NEW, "java/lang/Throwable");
        mv2.visitInsn(Opcodes.DUP);
        mv2.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Throwable", "<init>", "()V", false);
        mv2.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/Throwable", "getStackTrace", "()[Ljava/lang/StackTraceElement;", false);
        mv2.visitInsn(Opcodes.POP);
        mv2.visitInsn(Opcodes.RETURN);
        mv2.visitMaxs(0, 0);
        mv2.visitEnd();
        cwExtra.visitEnd();

        List<ForbiddenCallScanner.Violation> vExtra = exemptScanner.scanClass(cwExtra.toByteArray());
        assertTrue(vExtra.stream().anyMatch(x -> x.rule().equals("forbidden_owner:net/minecraft/CrashReport*")));
        assertTrue(vExtra.stream().anyMatch(x -> x.rule().equals("forbidden_owner:net/minecraftforge/logging/CrashReportExtender*")));
        assertTrue(vExtra.stream().anyMatch(x -> x.rule().startsWith("forbidden_member:java/lang/Throwable#getStackTrace")));

        // Wildcard or package-prefix exempt owners are rejected immediately.
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> new ForbiddenCallScanner(rules, java.util.Set.of("net/minecraft/CrashReport*")));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> new ForbiddenCallScanner(rules, java.util.Set.of("net/minecraft/")));
    }
}
