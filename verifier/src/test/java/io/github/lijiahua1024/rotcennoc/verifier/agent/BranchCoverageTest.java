package io.github.lijiahua1024.rotcennoc.verifier.agent;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Label;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.util.CheckClassAdapter;

import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BranchCoverageTest {

    @Test
    void instrumentsConditionalBranchesSwitchAndKernelConfigExemptAndPassesVerify(@TempDir Path tmp) throws Exception {
        byte[] raw = generateBranchyClass("pkg/BranchSample");
        Path out = tmp.resolve("coverage-actual.json");
        BranchCoverage.Session session = new BranchCoverage.Session(
                "actual",
                out,
                Set.of("io.example.TestMixin"),
                Map.of(),
                Map.of(),
                null,
                null
        );

        byte[] instrumented = session.transform(getClass().getClassLoader(), "pkg/BranchSample", raw);
        assertNotNull(instrumented, "Expected @MixinMerged class to be instrumented");

        byte[] kcBytes = generateKernelConfigStub();
        ClassLoader verifyLoader = new ClassLoader(getClass().getClassLoader()) {
            private final Class<?> kc = defineClass("io.github.lijiahua1024.rotcennoc.kernel.KernelConfig",
                    kcBytes, 0, kcBytes.length);

            @Override
            protected Class<?> findClass(String name) throws ClassNotFoundException {
                if ("io.github.lijiahua1024.rotcennoc.kernel.KernelConfig".equals(name)) return kc;
                return super.findClass(name);
            }
        };

        StringWriter sw = new StringWriter();
        CheckClassAdapter.verify(new ClassReader(instrumented), verifyLoader, false, new PrintWriter(sw));
        assertTrue(sw.toString().isBlank(), () -> "CheckClassAdapter failed:\n" + sw);

        Class<?> cls = defineWithKernelStub("pkg.BranchSample", instrumented);
        Object inst = cls.getDeclaredConstructor().newInstance();

        // Execute classify with positive only (misses negative branch) and switch with 0 and 2 (misses default).
        assertEquals(10, (int) cls.getMethod("classify", int.class).invoke(inst, 5));
        assertEquals(100, (int) cls.getMethod("switchOp", int.class).invoke(inst, 0));
        assertEquals(200, (int) cls.getMethod("switchOp", int.class).invoke(inst, 2));

        session.writeReport();
        JsonObject doc = JsonParser.parseString(Files.readString(out)).getAsJsonObject();
        assertEquals("actual", doc.get("side").getAsString());
        JsonArray methods = doc.getAsJsonArray("methods");
        assertEquals(2, methods.size());

        JsonObject classify = findMethod(methods, "pkg/BranchSample#classify(I)I");
        assertTrue(classify.get("hit").getAsBoolean());
        JsonArray cBranches = classify.getAsJsonArray("branches");
        assertEquals(2, cBranches.size());
        // Branch 0 is KernelConfig.isEnabled() check -> marked exempt
        assertEquals("KernelConfig.isEnabled", cBranches.get(0).getAsJsonObject().get("exempt").getAsString());
        assertTrue(cBranches.get(0).getAsJsonObject().get("taken").getAsBoolean()
                || cBranches.get(0).getAsJsonObject().get("notTaken").getAsBoolean());
        // Branch 1 (x <= 0) only took notTaken path so far
        assertFalse(cBranches.get(1).getAsJsonObject().get("taken").getAsBoolean());
        assertTrue(cBranches.get(1).getAsJsonObject().get("notTaken").getAsBoolean());

        // Now execute negative input -> both edges of branch 1 covered!
        assertEquals(-10, (int) cls.getMethod("classify", int.class).invoke(inst, -3));
        session.writeReport();
        doc = JsonParser.parseString(Files.readString(out)).getAsJsonObject();
        classify = findMethod(doc.getAsJsonArray("methods"), "pkg/BranchSample#classify(I)I");
        cBranches = classify.getAsJsonArray("branches");
        assertTrue(cBranches.get(1).getAsJsonObject().get("taken").getAsBoolean());
        assertTrue(cBranches.get(1).getAsJsonObject().get("notTaken").getAsBoolean());

        // Switch had cases 0, 2 and default; 1 was a gap pointing to default so only 3 unique targets exist.
        JsonObject swMethod = findMethod(doc.getAsJsonArray("methods"), "pkg/BranchSample#switchOp(I)I");
        JsonArray swCases = swMethod.getAsJsonArray("branches").get(0).getAsJsonObject().getAsJsonArray("cases");
        assertEquals(3, swCases.size());
        assertFalse(swCases.get(0).getAsJsonObject().get("hit").getAsBoolean()); // default not hit yet
        assertEquals(-1, (int) cls.getMethod("switchOp", int.class).invoke(inst, 99));
        session.writeReport();
        doc = JsonParser.parseString(Files.readString(out)).getAsJsonObject();
        swMethod = findMethod(doc.getAsJsonArray("methods"), "pkg/BranchSample#switchOp(I)I");
        swCases = swMethod.getAsJsonArray("branches").get(0).getAsJsonObject().getAsJsonArray("cases");
        for (int i = 0; i < swCases.size(); i++) {
            assertTrue(swCases.get(i).getAsJsonObject().get("hit").getAsBoolean());
        }
    }

    @Test
    void forgeAlignmentSelectsOnlyChangedBranchesAndAddedHelpers(@TempDir Path tmp) throws Exception {
        byte[] vanilla = generateForgeAlignedSample("pkg/TargetSample", false);
        byte[] forge = generateForgeAlignedSample("pkg/TargetSample", true);

        Path vanillaJar = tmp.resolve("vanilla.jar");
        try (JarOutputStream jos = new JarOutputStream(Files.newOutputStream(vanillaJar))) {
            jos.putNextEntry(new JarEntry("pkg/TargetSample.class"));
            jos.write(vanilla);
            jos.closeEntry();
        }
        Path out = tmp.resolve("coverage-forge.json");
        BranchCoverage.Session session = new BranchCoverage.Session(
                "forge",
                out,
                Set.of(),
                Map.of(),
                Map.of("pkg/TargetSample", Set.of("act")),
                vanillaJar,
                null
        );

        byte[] instrumented = session.transform(getClass().getClassLoader(), "pkg/TargetSample", forge);
        assertNotNull(instrumented);

        StringWriter sw = new StringWriter();
        CheckClassAdapter.verify(new ClassReader(instrumented), getClass().getClassLoader(), false, new PrintWriter(sw));
        assertTrue(sw.toString().isBlank(), () -> "CheckClassAdapter failed:\n" + sw);

        Class<?> cls = defineBytes("pkg.TargetSample", instrumented);
        Object inst = cls.getDeclaredConstructor().newInstance();
        // Exercise Forge-added branch both ways AND helper branch both ways, without taking vanilla's false branch.
        assertEquals(99, (int) cls.getMethod("act", int.class, boolean.class).invoke(inst, 10, true));
        assertEquals(20, (int) cls.getMethod("act", int.class, boolean.class).invoke(inst, 10, false));
        assertEquals(1, (int) cls.getMethod("act", int.class, boolean.class).invoke(inst, 0, false));

        session.writeReport();
        JsonObject doc = JsonParser.parseString(Files.readString(out)).getAsJsonObject();
        JsonArray methods = doc.getAsJsonArray("methods");
        assertEquals(2, methods.size(), "Expected act + forgeHelper");

        JsonObject act = findMethod(methods, "pkg/TargetSample#act(IZ)I");
        // Only the Forge-added branch (index 0: if (flag)) should be tracked, NOT vanilla's unchanged (x > 0).
        assertEquals(1, act.getAsJsonArray("branches").size());
        assertEquals(0, act.getAsJsonArray("branches").get(0).getAsJsonObject().get("index").getAsInt());
        assertTrue(act.getAsJsonArray("branches").get(0).getAsJsonObject().get("taken").getAsBoolean());
        assertTrue(act.getAsJsonArray("branches").get(0).getAsJsonObject().get("notTaken").getAsBoolean());

        JsonObject helper = findMethod(methods, "pkg/TargetSample#forgeHelper(I)I");
        assertEquals(1, helper.getAsJsonArray("branches").size());
        assertTrue(helper.getAsJsonArray("branches").get(0).getAsJsonObject().get("taken").getAsBoolean());
        assertTrue(helper.getAsJsonArray("branches").get(0).getAsJsonObject().get("notTaken").getAsBoolean());
    }

    @Test
    void forgePatchIntersectionIgnoresDecompilerDiffsAndSharedLineTryWithResources(@TempDir Path tmp) throws Exception {
        byte[] vanilla = generateDecompilerAndTryCloseSample("pkg/PatchIntersectSample", false);
        byte[] forge = generateDecompilerAndTryCloseSample("pkg/PatchIntersectSample", true);

        Path vanillaJar = tmp.resolve("vanilla.jar");
        try (JarOutputStream jos = new JarOutputStream(Files.newOutputStream(vanillaJar))) {
            jos.putNextEntry(new JarEntry("pkg/PatchIntersectSample.class"));
            jos.write(vanilla);
            jos.closeEntry();
        }
        Path userdevJar = tmp.resolve("userdev.jar");
        try (JarOutputStream jos = new JarOutputStream(Files.newOutputStream(userdevJar))) {
            jos.putNextEntry(new JarEntry("patches/pkg/PatchIntersectSample.java.patch"));
            // Line 20 is an added void call right before try-with-resources close (which shares line 20).
            // Line 30 is a genuine Forge-added branch.
            // Line 10 (decompiler polarity diff) is NOT in the patch.
            String patch = """
                    @@ -19,3 +19,4 @@
                      noop();
                    + forgeSideEffect();
                     }
                    @@ -29,2 +30,4 @@
                    + if (x > 5) {
                    +   return;
                    + }
                    """;
            jos.write(patch.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            jos.closeEntry();
        }

        Path out = tmp.resolve("coverage-forge.json");
        BranchCoverage.Session session = new BranchCoverage.Session(
                "forge",
                out,
                Set.of(),
                Map.of(),
                Map.of("pkg/PatchIntersectSample", Set.of("run")),
                vanillaJar,
                userdevJar
        );

        byte[] instrumented = session.transform(getClass().getClassLoader(), "pkg/PatchIntersectSample", forge);
        assertNotNull(instrumented);
        session.writeReport();
        JsonObject doc = JsonParser.parseString(Files.readString(out)).getAsJsonObject();
        JsonObject run = findMethod(doc.getAsJsonArray("methods"), "pkg/PatchIntersectSample#run(Ljava/lang/Object;I)V");
        // Only line 30's genuine Forge-added branch should be tracked; line 10's decompiler diff and
        // line 20's unchanged try-with-resources IFNULL must be ignored.
        JsonArray branches = run.getAsJsonArray("branches");
        assertEquals(1, branches.size());
        assertEquals(30, branches.get(0).getAsJsonObject().get("line").getAsInt());
    }

    @Test
    void forgeTargetsAndActualCalledByAttributeSharedClassMethodsPerTarget(@TempDir Path tmp) throws Exception {
        // 1. Forge side: two distinct target methods in the same class, each calling its own Forge helper.
        byte[] vanilla = generateTwoTargetForgeSample("pkg/MultiForgeSample", false);
        byte[] forge = generateTwoTargetForgeSample("pkg/MultiForgeSample", true);
        Path vanillaJar = tmp.resolve("vanilla-multi.jar");
        try (JarOutputStream jos = new JarOutputStream(Files.newOutputStream(vanillaJar))) {
            jos.putNextEntry(new JarEntry("pkg/MultiForgeSample.class"));
            jos.write(vanilla);
            jos.closeEntry();
        }
        Path forgeOut = tmp.resolve("coverage-forge-multi.json");
        BranchCoverage.Session forgeSession = new BranchCoverage.Session(
                "forge",
                forgeOut,
                Set.of(),
                Map.of(),
                Map.of("pkg/MultiForgeSample", Set.of("alpha", "beta")),
                vanillaJar,
                null
        );
        byte[] forgeInst = forgeSession.transform(getClass().getClassLoader(), "pkg/MultiForgeSample", forge);
        assertNotNull(forgeInst);
        forgeSession.writeReport();
        JsonObject forgeDoc = JsonParser.parseString(Files.readString(forgeOut)).getAsJsonObject();
        JsonArray forgeMethods = forgeDoc.getAsJsonArray("methods");

        JsonObject alpha = findMethod(forgeMethods, "pkg/MultiForgeSample#alpha(I)I");
        JsonObject helperA = findMethod(forgeMethods, "pkg/MultiForgeSample#helperA(I)I");
        JsonObject beta = findMethod(forgeMethods, "pkg/MultiForgeSample#beta(I)I");
        JsonObject helperB = findMethod(forgeMethods, "pkg/MultiForgeSample#helperB(I)I");
        assertEquals(1, alpha.getAsJsonArray("targets").size());
        assertEquals("pkg/MultiForgeSample#alpha", alpha.getAsJsonArray("targets").get(0).getAsString());
        assertEquals(1, helperA.getAsJsonArray("targets").size());
        assertEquals("pkg/MultiForgeSample#alpha", helperA.getAsJsonArray("targets").get(0).getAsString());
        assertEquals(1, beta.getAsJsonArray("targets").size());
        assertEquals("pkg/MultiForgeSample#beta", beta.getAsJsonArray("targets").get(0).getAsString());
        assertEquals(1, helperB.getAsJsonArray("targets").size());
        assertEquals("pkg/MultiForgeSample#beta", helperB.getAsJsonArray("targets").get(0).getAsString());

        // 2. Actual side: shared Mixin merged into two host methods plus a transitive helper and an uncalled orphan.
        byte[] actualRaw = generateSharedMixinSample("pkg/SharedActualSample");
        Path actualOut = tmp.resolve("coverage-actual-shared.json");
        BranchCoverage.Session actualSession = new BranchCoverage.Session(
                "actual",
                actualOut,
                Set.of("io.example.SharedMixin"),
                Map.of(),
                Map.of(),
                null,
                null
        );
        byte[] actualInst = actualSession.transform(getClass().getClassLoader(), "pkg/SharedActualSample", actualRaw);
        assertNotNull(actualInst);
        actualSession.writeReport();
        JsonObject actualDoc = JsonParser.parseString(Files.readString(actualOut)).getAsJsonObject();
        JsonArray actualMethods = actualDoc.getAsJsonArray("methods");

        JsonObject hAlpha = findMethod(actualMethods, "pkg/SharedActualSample#handler$aaa000$alphaHook(I)I");
        JsonObject subHelper = findMethod(actualMethods, "pkg/SharedActualSample#artynis$alphaSub(I)I");
        JsonObject hBeta = findMethod(actualMethods, "pkg/SharedActualSample#handler$aaa000$betaHook(I)I");
        JsonObject orphan = findMethod(actualMethods, "pkg/SharedActualSample#artynis$orphan(I)I");

        assertEquals(1, hAlpha.getAsJsonArray("calledBy").size());
        assertEquals("method_100(I)I", hAlpha.getAsJsonArray("calledBy").get(0).getAsString());
        assertEquals(1, subHelper.getAsJsonArray("calledBy").size());
        assertEquals("method_100(I)I", subHelper.getAsJsonArray("calledBy").get(0).getAsString());
        assertEquals(1, hBeta.getAsJsonArray("calledBy").size());
        assertEquals("method_200(I)I", hBeta.getAsJsonArray("calledBy").get(0).getAsString());
        assertFalse(orphan.has("calledBy"), "Uncalled orphan helper must have no calledBy attribution");
    }

    @Test
    void forgeInstrumentationTracksClinitHitAndChangedBranches(@TempDir Path tmp) throws Exception {
        byte[] vanilla = generateClinitSample("pkg/ClinitSample", false);
        byte[] forge = generateClinitSample("pkg/ClinitSample", true);

        Path vanillaJar = tmp.resolve("vanilla-clinit.jar");
        try (JarOutputStream jos = new JarOutputStream(Files.newOutputStream(vanillaJar))) {
            jos.putNextEntry(new JarEntry("pkg/ClinitSample.class"));
            jos.write(vanilla);
            jos.closeEntry();
        }
        Path userdevJar = tmp.resolve("userdev-clinit.jar");
        try (JarOutputStream jos = new JarOutputStream(Files.newOutputStream(userdevJar))) {
            jos.putNextEntry(new JarEntry("patches/pkg/ClinitSample.java.patch"));
            String patch = """
                    @@ -19,2 +20,4 @@
                    + if (Boolean.getBoolean("unused.flag")) {
                    +   VAL = 2;
                    + }
                    """;
            jos.write(patch.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            jos.closeEntry();
        }

        Path out = tmp.resolve("coverage-forge-clinit.json");
        BranchCoverage.Session session = new BranchCoverage.Session(
                "forge",
                out,
                Set.of(),
                Map.of(),
                Map.of("pkg/ClinitSample", Set.of("<clinit>()V")),
                vanillaJar,
                userdevJar
        );

        byte[] instrumented = session.transform(getClass().getClassLoader(), "pkg/ClinitSample", forge);
        assertNotNull(instrumented, "Expected <clinit> target class to be instrumented");

        StringWriter sw = new StringWriter();
        CheckClassAdapter.verify(new ClassReader(instrumented), getClass().getClassLoader(), false, new PrintWriter(sw));
        assertTrue(sw.toString().isBlank(), () -> "CheckClassAdapter failed:\n" + sw);

        Class<?> cls = defineBytes("pkg.ClinitSample", instrumented);
        // Trigger <clinit> execution by reading static field VAL
        assertEquals(1, cls.getField("VAL").getInt(null));

        session.writeReport();
        JsonObject doc = JsonParser.parseString(Files.readString(out)).getAsJsonObject();
        JsonObject clinit = findMethod(doc.getAsJsonArray("methods"), "pkg/ClinitSample#<clinit>()V");
        assertTrue(clinit.get("hit").getAsBoolean(), "Expected <clinit> method hit to be recorded");
        JsonArray branches = clinit.getAsJsonArray("branches");
        assertEquals(1, branches.size(), "Only the Forge-added branch in <clinit> should be tracked");
        JsonObject b0 = branches.get(0).getAsJsonObject();
        assertEquals(20, b0.get("line").getAsInt());
        assertTrue(b0.get("taken").getAsBoolean(), "Expected IFEQ taken edge hit when Boolean.getBoolean is false");
        assertFalse(b0.get("notTaken").getAsBoolean(), "Untaken edge should remain false");
    }

    private static byte[] generateClinitSample(String internalName, boolean forgeVersion) {
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS);
        cw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, internalName, null, "java/lang/Object", null);
        cw.visitField(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "VAL", "I", null, null).visitEnd();

        MethodVisitor mv = cw.visitMethod(Opcodes.ACC_STATIC, "<clinit>", "()V", null, null);
        mv.visitCode();
        // Line 10: unchanged vanilla branch
        Label l10 = new Label();
        Label after10 = new Label();
        mv.visitLabel(l10);
        mv.visitLineNumber(10, l10);
        mv.visitInsn(Opcodes.ICONST_1);
        mv.visitJumpInsn(Opcodes.IFEQ, after10);
        mv.visitInsn(Opcodes.ICONST_1);
        mv.visitFieldInsn(Opcodes.PUTSTATIC, internalName, "VAL", "I");
        mv.visitLabel(after10);

        if (forgeVersion) {
            // Line 20: Forge-added branch inside <clinit>
            Label l20 = new Label();
            Label after20 = new Label();
            mv.visitLabel(l20);
            mv.visitLineNumber(20, l20);
            mv.visitLdcInsn("artynis.clinit.test.unused.flag");
            mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/lang/Boolean", "getBoolean", "(Ljava/lang/String;)Z", false);
            mv.visitJumpInsn(Opcodes.IFEQ, after20);
            mv.visitInsn(Opcodes.ICONST_2);
            mv.visitFieldInsn(Opcodes.PUTSTATIC, internalName, "VAL", "I");
            mv.visitLabel(after20);
        }
        mv.visitInsn(Opcodes.RETURN);
        mv.visitMaxs(0, 0);
        mv.visitEnd();
        cw.visitEnd();
        return cw.toByteArray();
    }

    @Test
    void forgeSupersededTargetAlignsAgainstVanillaAndIgnoresUnchangedBranches(@TempDir Path tmp) throws Exception {
        byte[] vanilla = generateSupersededSample("pkg/SupersededSample", false);
        byte[] forge = generateSupersededSample("pkg/SupersededSample", true);

        Path vanillaJar = tmp.resolve("vanilla-superseded.jar");
        try (JarOutputStream jos = new JarOutputStream(Files.newOutputStream(vanillaJar))) {
            jos.putNextEntry(new JarEntry("pkg/SupersededSample.class"));
            jos.write(vanilla);
            jos.closeEntry();
        }
        Path userdevJar = tmp.resolve("userdev-superseded.jar");
        try (JarOutputStream jos = new JarOutputStream(Files.newOutputStream(userdevJar))) {
            jos.putNextEntry(new JarEntry("patches/pkg/SupersededSample.java.patch"));
            String patch = """
                    @@ -10,2 +10,2 @@
                    - public static int m_5489_(int a) {
                    -   int r = a + 1;
                    + public static int changeDimension(int a, int b) {
                    +   int r = a + b;
                    @@ -29,0 +29,3 @@
                    + if (b > 10) {
                    +   return 99;
                    + }
                    """;
            jos.write(patch.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            jos.closeEntry();
        }

        String forgeSig = "changeDimension(II)I";
        String vanillaSig = "m_5489_(I)I";
        Path out = tmp.resolve("coverage-forge-superseded.json");
        BranchCoverage.Session session = new BranchCoverage.Session(
                "forge",
                out,
                Set.of(),
                Map.of(),
                Map.of("pkg/SupersededSample", Set.of(forgeSig)),
                Map.of("pkg/SupersededSample#" + forgeSig, vanillaSig),
                vanillaJar,
                userdevJar
        );

        byte[] instrumented = session.transform(getClass().getClassLoader(), "pkg/SupersededSample", forge);
        assertNotNull(instrumented);
        StringWriter sw = new StringWriter();
        CheckClassAdapter.verify(new ClassReader(instrumented), getClass().getClassLoader(), false, new PrintWriter(sw));
        assertTrue(sw.toString().isBlank(), () -> "CheckClassAdapter failed:\n" + sw);

        Class<?> cls = defineBytes("pkg.SupersededSample", instrumented);
        assertEquals(99, (int) cls.getMethod("changeDimension", int.class, int.class).invoke(null, 5, 20));
        assertEquals(7, (int) cls.getMethod("changeDimension", int.class, int.class).invoke(null, 5, 2));

        session.writeReport();
        JsonObject doc = JsonParser.parseString(Files.readString(out)).getAsJsonObject();
        JsonObject method = findMethod(doc.getAsJsonArray("methods"), "pkg/SupersededSample#" + forgeSig);
        assertTrue(method.get("hit").getAsBoolean());
        // Only the Forge-added branch at line 29 is tracked; unchanged vanilla branch at line 20 is ignored.
        JsonArray branches = method.getAsJsonArray("branches");
        assertEquals(1, branches.size());
        JsonObject b0 = branches.get(0).getAsJsonObject();
        assertEquals(29, b0.get("line").getAsInt());
        assertTrue(b0.get("taken").getAsBoolean());
        assertTrue(b0.get("notTaken").getAsBoolean());
    }

    private static byte[] generateSupersededSample(String internalName, boolean forgeVersion) {
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS);
        cw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, internalName, null, "java/lang/Object", null);

        MethodVisitor mv = cw.visitMethod(
                Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC,
                forgeVersion ? "changeDimension" : "m_5489_",
                forgeVersion ? "(II)I" : "(I)I",
                null,
                null
        );
        mv.visitCode();
        Label l10 = new Label();
        mv.visitLabel(l10);
        mv.visitLineNumber(10, l10);
        mv.visitVarInsn(Opcodes.ILOAD, 0);
        if (forgeVersion) {
            mv.visitVarInsn(Opcodes.ILOAD, 1);
            mv.visitInsn(Opcodes.IADD);
            mv.visitVarInsn(Opcodes.ISTORE, 2);
        } else {
            mv.visitInsn(Opcodes.ICONST_1);
            mv.visitInsn(Opcodes.IADD);
            mv.visitVarInsn(Opcodes.ISTORE, 1);
        }
        // Line 20: unchanged vanilla branch (always false on server, e.g. !isClientSide)
        Label l20 = new Label();
        Label after20 = new Label();
        mv.visitLabel(l20);
        mv.visitLineNumber(20, l20);
        mv.visitVarInsn(Opcodes.ILOAD, 0);
        mv.visitJumpInsn(Opcodes.IFGE, after20);
        mv.visitInsn(Opcodes.ICONST_0);
        mv.visitInsn(Opcodes.IRETURN);
        mv.visitLabel(after20);

        if (forgeVersion) {
            // Line 29: Forge-added branch
            Label l29 = new Label();
            Label after29 = new Label();
            mv.visitLabel(l29);
            mv.visitLineNumber(29, l29);
            mv.visitVarInsn(Opcodes.ILOAD, 1);
            mv.visitIntInsn(Opcodes.BIPUSH, 10);
            mv.visitJumpInsn(Opcodes.IF_ICMPLE, after29);
            mv.visitIntInsn(Opcodes.BIPUSH, 99);
            mv.visitInsn(Opcodes.IRETURN);
            mv.visitLabel(after29);
        }
        mv.visitVarInsn(Opcodes.ILOAD, forgeVersion ? 2 : 1);
        mv.visitInsn(Opcodes.IRETURN);
        mv.visitMaxs(0, 0);
        mv.visitEnd();
        cw.visitEnd();
        return cw.toByteArray();
    }

    private static byte[] generateTwoTargetForgeSample(String internalName, boolean forgeVersion) {
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS);
        cw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, internalName, null, "java/lang/Object", null);

        for (String pair : new String[]{"alpha:helperA", "beta:helperB"}) {
            String[] parts = pair.split(":");
            MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, parts[0], "(I)I", null, null);
            mv.visitCode();
            if (forgeVersion) {
                mv.visitVarInsn(Opcodes.ILOAD, 0);
                mv.visitMethodInsn(Opcodes.INVOKESTATIC, internalName, parts[1], "(I)I", false);
                mv.visitInsn(Opcodes.IRETURN);
            } else {
                mv.visitVarInsn(Opcodes.ILOAD, 0);
                mv.visitInsn(Opcodes.IRETURN);
            }
            mv.visitMaxs(0, 0);
            mv.visitEnd();

            if (forgeVersion) {
                MethodVisitor hm = cw.visitMethod(Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC, parts[1], "(I)I", null, null);
                hm.visitCode();
                Label l = new Label();
                hm.visitVarInsn(Opcodes.ILOAD, 0);
                hm.visitJumpInsn(Opcodes.IFLE, l);
                hm.visitInsn(Opcodes.ICONST_1);
                hm.visitInsn(Opcodes.IRETURN);
                hm.visitLabel(l);
                hm.visitInsn(Opcodes.ICONST_0);
                hm.visitInsn(Opcodes.IRETURN);
                hm.visitMaxs(0, 0);
                hm.visitEnd();
            }
        }
        cw.visitEnd();
        return cw.toByteArray();
    }

    private static byte[] generateSharedMixinSample(String internalName) {
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS);
        cw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, internalName, null, "java/lang/Object", null);

        // Non-@MixinMerged host method_100 calls handler$aaa000$alphaHook
        MethodVisitor m1 = cw.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "method_100", "(I)I", null, null);
        m1.visitCode();
        m1.visitVarInsn(Opcodes.ILOAD, 0);
        m1.visitMethodInsn(Opcodes.INVOKESTATIC, internalName, "handler$aaa000$alphaHook", "(I)I", false);
        m1.visitInsn(Opcodes.IRETURN);
        m1.visitMaxs(0, 0);
        m1.visitEnd();

        // Non-@MixinMerged host method_200 calls handler$aaa000$betaHook
        MethodVisitor m2 = cw.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "method_200", "(I)I", null, null);
        m2.visitCode();
        m2.visitVarInsn(Opcodes.ILOAD, 0);
        m2.visitMethodInsn(Opcodes.INVOKESTATIC, internalName, "handler$aaa000$betaHook", "(I)I", false);
        m2.visitInsn(Opcodes.IRETURN);
        m2.visitMaxs(0, 0);
        m2.visitEnd();

        // @MixinMerged alphaHook calls @MixinMerged artynis$alphaSub
        MethodVisitor ha = cw.visitMethod(Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC, "handler$aaa000$alphaHook", "(I)I", null, null);
        AnnotationVisitor ava = ha.visitAnnotation("Lorg/spongepowered/asm/mixin/transformer/meta/MixinMerged;", false);
        ava.visit("mixin", "io.example.SharedMixin");
        ava.visitEnd();
        ha.visitCode();
        ha.visitVarInsn(Opcodes.ILOAD, 0);
        ha.visitMethodInsn(Opcodes.INVOKESTATIC, internalName, "artynis$alphaSub", "(I)I", false);
        ha.visitInsn(Opcodes.IRETURN);
        ha.visitMaxs(0, 0);
        ha.visitEnd();

        // @MixinMerged artynis$alphaSub (transitive helper)
        MethodVisitor sub = cw.visitMethod(Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC, "artynis$alphaSub", "(I)I", null, null);
        AnnotationVisitor avs = sub.visitAnnotation("Lorg/spongepowered/asm/mixin/transformer/meta/MixinMerged;", false);
        avs.visit("mixin", "io.example.SharedMixin");
        avs.visitEnd();
        sub.visitCode();
        Label ls = new Label();
        sub.visitVarInsn(Opcodes.ILOAD, 0);
        sub.visitJumpInsn(Opcodes.IFLE, ls);
        sub.visitInsn(Opcodes.ICONST_1);
        sub.visitInsn(Opcodes.IRETURN);
        sub.visitLabel(ls);
        sub.visitInsn(Opcodes.ICONST_0);
        sub.visitInsn(Opcodes.IRETURN);
        sub.visitMaxs(0, 0);
        sub.visitEnd();

        // @MixinMerged betaHook
        MethodVisitor hb = cw.visitMethod(Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC, "handler$aaa000$betaHook", "(I)I", null, null);
        AnnotationVisitor avb = hb.visitAnnotation("Lorg/spongepowered/asm/mixin/transformer/meta/MixinMerged;", false);
        avb.visit("mixin", "io.example.SharedMixin");
        avb.visitEnd();
        hb.visitCode();
        hb.visitVarInsn(Opcodes.ILOAD, 0);
        hb.visitInsn(Opcodes.IRETURN);
        hb.visitMaxs(0, 0);
        hb.visitEnd();

        // @MixinMerged artynis$orphan (uncalled)
        MethodVisitor orp = cw.visitMethod(Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC, "artynis$orphan", "(I)I", null, null);
        AnnotationVisitor avo = orp.visitAnnotation("Lorg/spongepowered/asm/mixin/transformer/meta/MixinMerged;", false);
        avo.visit("mixin", "io.example.SharedMixin");
        avo.visitEnd();
        orp.visitCode();
        orp.visitVarInsn(Opcodes.ILOAD, 0);
        orp.visitInsn(Opcodes.IRETURN);
        orp.visitMaxs(0, 0);
        orp.visitEnd();

        cw.visitEnd();
        return cw.toByteArray();
    }

    private static byte[] generateDecompilerAndTryCloseSample(String internalName, boolean forgeVersion) {
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS);
        cw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, internalName, null, "java/lang/Object", null);

        MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "run", "(Ljava/lang/Object;I)V", null, null);
        mv.visitCode();
        // Line 10: unchanged vanilla logic with different branch opcode (IFNE vs IFEQ) due to decompiler/recompiler.
        Label l10 = new Label();
        Label after10 = new Label();
        mv.visitLabel(l10);
        mv.visitLineNumber(10, l10);
        mv.visitVarInsn(Opcodes.ILOAD, 1);
        mv.visitJumpInsn(forgeVersion ? Opcodes.IFEQ : Opcodes.IFNE, after10);
        mv.visitInsn(Opcodes.NOP);
        mv.visitLabel(after10);

        // Line 20: Forge adds a void call right before try-with-resources synthetic `if (r != null) r.hashCode();`
        Label l20 = new Label();
        mv.visitLabel(l20);
        mv.visitLineNumber(20, l20);
        if (forgeVersion) {
            mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/lang/System", "gc", "()V", false);
        }
        Label afterClose = new Label();
        mv.visitVarInsn(Opcodes.ALOAD, 0);
        mv.visitJumpInsn(Opcodes.IFNULL, afterClose);
        mv.visitVarInsn(Opcodes.ALOAD, 0);
        mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/Object", "hashCode", "()I", false);
        mv.visitInsn(Opcodes.POP);
        mv.visitLabel(afterClose);

        // Line 30: genuine Forge-added conditional branch.
        if (forgeVersion) {
            Label l30 = new Label();
            Label after30 = new Label();
            mv.visitLabel(l30);
            mv.visitLineNumber(30, l30);
            mv.visitVarInsn(Opcodes.ILOAD, 1);
            mv.visitInsn(Opcodes.ICONST_5);
            mv.visitJumpInsn(Opcodes.IF_ICMPLE, after30);
            mv.visitInsn(Opcodes.RETURN);
            mv.visitLabel(after30);
        }
        mv.visitInsn(Opcodes.RETURN);
        mv.visitMaxs(0, 0);
        mv.visitEnd();

        cw.visitEnd();
        return cw.toByteArray();
    }

    private static JsonObject findMethod(JsonArray methods, String key) {
        for (int i = 0; i < methods.size(); i++) {
            JsonObject obj = methods.get(i).getAsJsonObject();
            if (key.equals(obj.get("key").getAsString())) {
                return obj;
            }
        }
        throw new AssertionError("Method not found in coverage JSON: " + key);
    }

    private static Class<?> defineBytes(String dotName, byte[] bytes) {
        return new ClassLoader(BranchCoverageTest.class.getClassLoader()) {
            Class<?> define() {
                return defineClass(dotName, bytes, 0, bytes.length);
            }
        }.define();
    }

    private static Class<?> defineWithKernelStub(String dotName, byte[] bytes) throws ClassNotFoundException {
        byte[] kcBytes = generateKernelConfigStub();
        ClassLoader loader = new ClassLoader(BranchCoverageTest.class.getClassLoader()) {
            private final Class<?> kc = defineClass("io.github.lijiahua1024.rotcennoc.kernel.KernelConfig",
                    kcBytes, 0, kcBytes.length);
            private final Class<?> target = defineClass(dotName, bytes, 0, bytes.length);

            @Override
            protected Class<?> findClass(String name) throws ClassNotFoundException {
                if ("io.github.lijiahua1024.rotcennoc.kernel.KernelConfig".equals(name)) return kc;
                if (dotName.equals(name)) return target;
                return super.findClass(name);
            }
        };
        return loader.loadClass(dotName);
    }

    private static byte[] generateKernelConfigStub() {
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS);
        cw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC | Opcodes.ACC_FINAL,
                "io/github/lijiahua1024/rotcennoc/kernel/KernelConfig", null, "java/lang/Object", null);
        MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "isEnabled", "()Z", null, null);
        mv.visitCode();
        mv.visitInsn(Opcodes.ICONST_1);
        mv.visitInsn(Opcodes.IRETURN);
        mv.visitMaxs(0, 0);
        mv.visitEnd();
        cw.visitEnd();
        return cw.toByteArray();
    }

    private static byte[] generateBranchyClass(String internalName) {
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS);
        cw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, internalName, null, "java/lang/Object", null);

        MethodVisitor init = cw.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        init.visitCode();
        init.visitVarInsn(Opcodes.ALOAD, 0);
        init.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        init.visitInsn(Opcodes.RETURN);
        init.visitMaxs(0, 0);
        init.visitEnd();

        // classify(int x): checks KernelConfig.isEnabled() then x <= 0
        MethodVisitor clsMv = cw.visitMethod(Opcodes.ACC_PUBLIC, "classify", "(I)I", null, null);
        AnnotationVisitor av1 = clsMv.visitAnnotation("Lorg/spongepowered/asm/mixin/transformer/meta/MixinMerged;", false);
        av1.visit("mixin", "io.example.TestMixin");
        av1.visitEnd();
        clsMv.visitCode();
        Label disabled = new Label();
        Label nonPos = new Label();
        clsMv.visitMethodInsn(Opcodes.INVOKESTATIC,
                "io/github/lijiahua1024/rotcennoc/kernel/KernelConfig", "isEnabled", "()Z", false);
        clsMv.visitJumpInsn(Opcodes.IFEQ, disabled);
        clsMv.visitVarInsn(Opcodes.ILOAD, 1);
        clsMv.visitJumpInsn(Opcodes.IFLE, nonPos);
        clsMv.visitIntInsn(Opcodes.BIPUSH, 10);
        clsMv.visitInsn(Opcodes.IRETURN);
        clsMv.visitLabel(nonPos);
        clsMv.visitIntInsn(Opcodes.BIPUSH, -10);
        clsMv.visitInsn(Opcodes.IRETURN);
        clsMv.visitLabel(disabled);
        clsMv.visitInsn(Opcodes.ICONST_0);
        clsMv.visitInsn(Opcodes.IRETURN);
        clsMv.visitMaxs(0, 0);
        clsMv.visitEnd();

        // switchOp(int x): tableswitch 0..2 where 1 is a gap -> dflt
        MethodVisitor swMv = cw.visitMethod(Opcodes.ACC_PUBLIC, "switchOp", "(I)I", null, null);
        AnnotationVisitor av2 = swMv.visitAnnotation("Lorg/spongepowered/asm/mixin/transformer/meta/MixinMerged;", false);
        av2.visit("mixin", "io.example.TestMixin");
        av2.visitEnd();
        swMv.visitCode();
        Label l0 = new Label();
        Label l2 = new Label();
        Label lDef = new Label();
        swMv.visitVarInsn(Opcodes.ILOAD, 1);
        swMv.visitTableSwitchInsn(0, 2, lDef, l0, lDef, l2);
        swMv.visitLabel(l0);
        swMv.visitIntInsn(Opcodes.BIPUSH, 100);
        swMv.visitInsn(Opcodes.IRETURN);
        swMv.visitLabel(l2);
        swMv.visitIntInsn(Opcodes.SIPUSH, 200);
        swMv.visitInsn(Opcodes.IRETURN);
        swMv.visitLabel(lDef);
        swMv.visitInsn(Opcodes.ICONST_M1);
        swMv.visitInsn(Opcodes.IRETURN);
        swMv.visitMaxs(0, 0);
        swMv.visitEnd();

        cw.visitEnd();
        return cw.toByteArray();
    }

    private static byte[] generateForgeAlignedSample(String internalName, boolean forgeVersion) {
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS);
        cw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, internalName, null, "java/lang/Object", null);

        MethodVisitor init = cw.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        init.visitCode();
        init.visitVarInsn(Opcodes.ALOAD, 0);
        init.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        init.visitInsn(Opcodes.RETURN);
        init.visitMaxs(0, 0);
        init.visitEnd();

        MethodVisitor act = cw.visitMethod(Opcodes.ACC_PUBLIC, "act", "(IZ)I", null, null);
        act.visitCode();
        if (forgeVersion) {
            Label notFlag = new Label();
            act.visitVarInsn(Opcodes.ILOAD, 2);
            act.visitJumpInsn(Opcodes.IFEQ, notFlag);
            act.visitIntInsn(Opcodes.BIPUSH, 99);
            act.visitInsn(Opcodes.IRETURN);
            act.visitLabel(notFlag);
            act.visitVarInsn(Opcodes.ILOAD, 1);
            act.visitMethodInsn(Opcodes.INVOKESTATIC, internalName, "forgeHelper", "(I)I", false);
            act.visitVarInsn(Opcodes.ISTORE, 3);
            // Unchanged vanilla branch below (using shifted local 3)
            Label neg = new Label();
            act.visitVarInsn(Opcodes.ILOAD, 3);
            act.visitJumpInsn(Opcodes.IFLT, neg);
            act.visitVarInsn(Opcodes.ILOAD, 3);
            act.visitInsn(Opcodes.IRETURN);
            act.visitLabel(neg);
            act.visitInsn(Opcodes.ICONST_0);
            act.visitInsn(Opcodes.IRETURN);
        } else {
            Label neg = new Label();
            act.visitVarInsn(Opcodes.ILOAD, 1);
            act.visitJumpInsn(Opcodes.IFLT, neg);
            act.visitVarInsn(Opcodes.ILOAD, 1);
            act.visitInsn(Opcodes.IRETURN);
            act.visitLabel(neg);
            act.visitInsn(Opcodes.ICONST_0);
            act.visitInsn(Opcodes.IRETURN);
        }
        act.visitMaxs(0, 0);
        act.visitEnd();

        if (forgeVersion) {
            MethodVisitor helper = cw.visitMethod(Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC, "forgeHelper", "(I)I", null, null);
            helper.visitCode();
            Label zero = new Label();
            helper.visitVarInsn(Opcodes.ILOAD, 0);
            helper.visitJumpInsn(Opcodes.IFLE, zero);
            helper.visitVarInsn(Opcodes.ILOAD, 0);
            helper.visitInsn(Opcodes.ICONST_2);
            helper.visitInsn(Opcodes.IMUL);
            helper.visitInsn(Opcodes.IRETURN);
            helper.visitLabel(zero);
            helper.visitInsn(Opcodes.ICONST_1);
            helper.visitInsn(Opcodes.IRETURN);
            helper.visitMaxs(0, 0);
            helper.visitEnd();
        }

        cw.visitEnd();
        return cw.toByteArray();
    }
}
