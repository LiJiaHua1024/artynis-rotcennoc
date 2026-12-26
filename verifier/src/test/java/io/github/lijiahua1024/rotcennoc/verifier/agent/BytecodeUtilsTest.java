package io.github.lijiahua1024.rotcennoc.verifier.agent;

import io.github.lijiahua1024.rotcennoc.verifier.agent.boot.CoverageRuntime;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Label;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.util.CheckClassAdapter;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BytecodeUtilsTest {

    @Test
    void pureMethodBodyMutationIsEligibleAndSplicesCleanly() throws Exception {
        byte[] loadedOrig = generateSampleClass("pkg/Sample", 10, true, false, false, false, false, 1);
        // Clean compiled version has an extra unrelated synthetic lambda name shift vs loadedOrig
        byte[] cleanCompiled = generateSampleClass("pkg/Sample", 10, false, false, false, false, false, 1);
        byte[] mutatedCompiled = generateSampleClass("pkg/Sample", 99, false, false, false, false, false, 1);

        BytecodeUtils.SpliceResult res = BytecodeUtils.analyzeAndSplice(
                loadedOrig, cleanCompiled, mutatedCompiled, getClass().getClassLoader());
        assertTrue(res.eligible(), () -> "Expected eligible, got: " + res.reason());
        assertEquals(List.of("compute(I)I"), res.changedMethods());
        assertNotNull(res.splicedBytes());

        // Load spliced bytes and confirm compute(5) returns 5 + 99 = 104 while preserving orig's unrelated method
        Class<?> cls = defineBytes("pkg.Sample", res.splicedBytes());
        Object inst = cls.getDeclaredConstructor().newInstance();
        int val = (int) cls.getMethod("compute", int.class).invoke(inst, 5);
        assertEquals(104, val);
    }

    @Test
    void rejectsAddedFieldChangedFieldSuperclassAddedMethodAndClinit() {
        byte[] clean = generateSampleClass("pkg/Struct", 10, false, false, false, false, false, 1);

        // Added field
        byte[] addedField = generateSampleClass("pkg/Struct", 10, false, true, false, false, false, 1);
        assertFalse(BytecodeUtils.analyzeAndSplice(clean, clean, addedField, null).eligible());

        // Added method
        byte[] addedMethod = generateSampleClass("pkg/Struct", 10, false, false, true, false, false, 1);
        assertFalse(BytecodeUtils.analyzeAndSplice(clean, clean, addedMethod, null).eligible());

        // Static final constant changed
        byte[] changedConst = generateSampleClass("pkg/Struct", 10, false, false, false, false, false, 2);
        assertFalse(BytecodeUtils.analyzeAndSplice(clean, clean, changedConst, null).eligible());

        // Static initializer <clinit> changed
        byte[] changedClinit = generateSampleClass("pkg/Struct", 10, false, false, false, true, false, 1);
        BytecodeUtils.SpliceResult clinitRes = BytecodeUtils.analyzeAndSplice(clean, clean, changedClinit, null);
        assertFalse(clinitRes.eligible());
        assertTrue(clinitRes.reason().contains("<clinit>"));

        // Interface changed
        byte[] changedIface = generateSampleClass("pkg/Struct", 10, false, false, false, false, true, 1);
        assertFalse(BytecodeUtils.analyzeAndSplice(clean, clean, changedIface, null).eligible());
    }

    @Test
    void behaviorDigestIgnoresDebugLineNumbersAndDetectsOpcodeChange() {
        byte[] withDebug = generateSampleClass("pkg/DigestTest", 10, false, false, false, false, false, 1);
        byte[] withoutDebug = stripDebugInfo(withDebug);
        byte[] mutated = generateSampleClass("pkg/DigestTest", 11, false, false, false, false, false, 1);

        assertEquals(BytecodeUtils.classBehaviorDigest(withDebug), BytecodeUtils.classBehaviorDigest(withoutDebug));
        assertNull(BytecodeUtils.firstBehaviorDifference(withDebug, withoutDebug));
        assertNotEquals(BytecodeUtils.classBehaviorDigest(withDebug), BytecodeUtils.classBehaviorDigest(mutated));
        assertNotNull(BytecodeUtils.firstBehaviorDifference(withDebug, mutated));

        // ASM maps the JVM Deprecated attribute to synthetic bit ACC_DEPRECATED (0x20000),
        // which HotSpot JvmtiClassFileReconstituter omits on readback.
        org.objectweb.asm.tree.ClassNode depCn = BytecodeUtils.parseCodeOnly(withoutDebug);
        depCn.access |= Opcodes.ACC_DEPRECATED;
        ClassWriter depCw = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        depCn.accept(depCw);
        byte[] withDeprecatedAttr = depCw.toByteArray();
        assertEquals(BytecodeUtils.classBehaviorDigest(withoutDebug), BytecodeUtils.classBehaviorDigest(withDeprecatedAttr));
        assertNull(BytecodeUtils.firstBehaviorDifference(withoutDebug, withDeprecatedAttr));
    }

    @Test
    void coverageInstrumentationRecordsExecutedMethods() throws Exception {
        byte[] raw = generateSampleClass("pkg/CovTarget", 7, false, false, false, false, false, 1);
        byte[] instrumented = BytecodeUtils.instrumentForCoverage("pkg/CovTarget", raw, getClass().getClassLoader());
        Class<?> cls = defineBytes("pkg.CovTarget", instrumented);

        CoverageRuntime.beginRecording();
        Object inst = cls.getDeclaredConstructor().newInstance();
        int r = (int) cls.getMethod("compute", int.class).invoke(inst, 3);
        List<String> hits = CoverageRuntime.endRecordingAndSnapshot();

        assertEquals(10, r);
        assertTrue(hits.contains("pkg/CovTarget#<init>()V"), () -> "Missing <init> in " + hits);
        assertTrue(hits.contains("pkg/CovTarget#compute(I)I"), () -> "Missing compute in " + hits);
        assertFalse(hits.contains("pkg/CovTarget#unused()I"), () -> "Unexpected unused in " + hits);
    }

    @Test
    void coverageInstrumentationPassesAsmVerifyWithLoopAndTryCatchAtBciZero() throws Exception {
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS);
        cw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER, "pkg/ComplexFlow", null, "java/lang/Object", null);

        MethodVisitor init = cw.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        init.visitCode();
        init.visitVarInsn(Opcodes.ALOAD, 0);
        init.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        init.visitInsn(Opcodes.RETURN);
        init.visitMaxs(0, 0);
        init.visitEnd();

        // Loop whose header is at bci 0 (F_SAME frame at bci 0)
        MethodVisitor loop0 = cw.visitMethod(Opcodes.ACC_PUBLIC, "countdownAtZero", "(I)I", null, null);
        loop0.visitCode();
        Label head0 = new Label();
        Label done0 = new Label();
        loop0.visitLabel(head0);
        loop0.visitVarInsn(Opcodes.ILOAD, 1);
        loop0.visitJumpInsn(Opcodes.IFLE, done0);
        loop0.visitIincInsn(1, -1);
        loop0.visitJumpInsn(Opcodes.GOTO, head0);
        loop0.visitLabel(done0);
        loop0.visitVarInsn(Opcodes.ILOAD, 1);
        loop0.visitInsn(Opcodes.IRETURN);
        loop0.visitMaxs(0, 0);
        loop0.visitEnd();

        // Loop with local state and branch merge
        MethodVisitor loop = cw.visitMethod(Opcodes.ACC_PUBLIC, "sumLoop", "(I)I", null, null);
        loop.visitCode();
        Label head = new Label();
        Label done = new Label();
        loop.visitInsn(Opcodes.ICONST_0);
        loop.visitVarInsn(Opcodes.ISTORE, 2);
        loop.visitLabel(head);
        loop.visitVarInsn(Opcodes.ILOAD, 1);
        loop.visitJumpInsn(Opcodes.IFLE, done);
        loop.visitVarInsn(Opcodes.ILOAD, 2);
        loop.visitVarInsn(Opcodes.ILOAD, 1);
        loop.visitInsn(Opcodes.IADD);
        loop.visitVarInsn(Opcodes.ISTORE, 2);
        loop.visitIincInsn(1, -1);
        loop.visitJumpInsn(Opcodes.GOTO, head);
        loop.visitLabel(done);
        loop.visitVarInsn(Opcodes.ILOAD, 2);
        loop.visitInsn(Opcodes.IRETURN);
        loop.visitMaxs(0, 0);
        loop.visitEnd();

        // Try-catch starting at bci 0
        MethodVisitor tc = cw.visitMethod(Opcodes.ACC_PUBLIC, "safeDiv", "(II)I", null, null);
        tc.visitCode();
        Label tryStart = new Label();
        Label tryEnd = new Label();
        Label catchHandler = new Label();
        tc.visitTryCatchBlock(tryStart, tryEnd, catchHandler, "java/lang/ArithmeticException");
        tc.visitLabel(tryStart);
        tc.visitVarInsn(Opcodes.ILOAD, 1);
        tc.visitVarInsn(Opcodes.ILOAD, 2);
        tc.visitInsn(Opcodes.IDIV);
        tc.visitLabel(tryEnd);
        tc.visitInsn(Opcodes.IRETURN);
        tc.visitLabel(catchHandler);
        tc.visitInsn(Opcodes.POP);
        tc.visitInsn(Opcodes.ICONST_M1);
        tc.visitInsn(Opcodes.IRETURN);
        tc.visitMaxs(0, 0);
        tc.visitEnd();

        cw.visitEnd();
        byte[] raw = cw.toByteArray();
        byte[] instrumented = BytecodeUtils.instrumentForCoverage("pkg/ComplexFlow", raw, getClass().getClassLoader());

        StringWriter sw = new StringWriter();
        CheckClassAdapter.verify(new ClassReader(instrumented), getClass().getClassLoader(), false, new PrintWriter(sw));
        assertTrue(sw.toString().isBlank(), () -> "CheckClassAdapter failed:\n" + sw);

        Class<?> cls = defineBytes("pkg.ComplexFlow", instrumented);
        CoverageRuntime.beginRecording();
        Object inst = cls.getDeclaredConstructor().newInstance();
        int c0 = (int) cls.getMethod("countdownAtZero", int.class).invoke(inst, 4);
        int s = (int) cls.getMethod("sumLoop", int.class).invoke(inst, 5);
        int d = (int) cls.getMethod("safeDiv", int.class, int.class).invoke(inst, 10, 0);
        List<String> hits = CoverageRuntime.endRecordingAndSnapshot();

        assertEquals(0, c0);
        assertEquals(15, s);
        assertEquals(-1, d);
        assertTrue(hits.contains("pkg/ComplexFlow#countdownAtZero(I)I"));
        assertTrue(hits.contains("pkg/ComplexFlow#sumLoop(I)I"));
        assertTrue(hits.contains("pkg/ComplexFlow#safeDiv(II)I"));
    }

    public static class InheritedBase {
        protected int baseVal = 7;

        public int baseDouble(int x) {
            return x * 2;
        }
    }

    @Test
    void spliceAllowsInheritedSuperclassMethodAndFieldCalls() throws Exception {
        String baseInternal = InheritedBase.class.getName().replace('.', '/');
        byte[] cleanSub = generateSubClass("pkg/ChildSample", baseInternal, 1);
        byte[] mutSub = generateSubClass("pkg/ChildSample", baseInternal, 10);

        BytecodeUtils.SpliceResult res = BytecodeUtils.analyzeAndSplice(
                cleanSub, cleanSub, mutSub, getClass().getClassLoader());
        assertTrue(res.eligible(), () -> "Expected eligible, got: " + res.reason());
        assertEquals(List.of("calc(I)I"), res.changedMethods());

        Class<?> cls = defineBytes("pkg.ChildSample", res.splicedBytes());
        Object inst = cls.getDeclaredConstructor().newInstance();
        int r = (int) cls.getMethod("calc", int.class).invoke(inst, 5);
        // baseDouble(5)=10 + baseVal(7) + bonus(10) = 27
        assertEquals(27, r);
    }

    private static byte[] generateSubClass(String internalName, String superInternal, int bonus) {
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS);
        cw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER, internalName, null, superInternal, null);

        MethodVisitor init = cw.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        init.visitCode();
        init.visitVarInsn(Opcodes.ALOAD, 0);
        init.visitMethodInsn(Opcodes.INVOKESPECIAL, superInternal, "<init>", "()V", false);
        init.visitInsn(Opcodes.RETURN);
        init.visitMaxs(0, 0);
        init.visitEnd();

        // Mirrors javac bytecode: invokes inherited baseDouble and reads inherited baseVal with owner=SubClass
        MethodVisitor calc = cw.visitMethod(Opcodes.ACC_PUBLIC, "calc", "(I)I", null, null);
        calc.visitCode();
        calc.visitVarInsn(Opcodes.ALOAD, 0);
        calc.visitVarInsn(Opcodes.ILOAD, 1);
        calc.visitMethodInsn(Opcodes.INVOKEVIRTUAL, internalName, "baseDouble", "(I)I", false);
        calc.visitVarInsn(Opcodes.ALOAD, 0);
        calc.visitFieldInsn(Opcodes.GETFIELD, internalName, "baseVal", "I");
        calc.visitInsn(Opcodes.IADD);
        calc.visitIntInsn(Opcodes.BIPUSH, bonus);
        calc.visitInsn(Opcodes.IADD);
        calc.visitInsn(Opcodes.IRETURN);
        calc.visitMaxs(0, 0);
        calc.visitEnd();

        cw.visitEnd();
        return cw.toByteArray();
    }

    private static byte[] stripDebugInfo(byte[] bytes) {
        org.objectweb.asm.tree.ClassNode cn = BytecodeUtils.parseCodeOnly(bytes);
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        cn.accept(cw);
        return cw.toByteArray();
    }

    private static Class<?> defineBytes(String dotName, byte[] bytes) {
        return new ClassLoader(BytecodeUtilsTest.class.getClassLoader()) {
            Class<?> define() {
                return defineClass(dotName, bytes, 0, bytes.length);
            }
        }.define();
    }

    private static byte[] generateSampleClass(
            String internalName,
            int addend,
            boolean includeExtraOrigHelper,
            boolean addExtraField,
            boolean addExtraMethod,
            boolean changeClinit,
            boolean addInterface,
            int constVal
    ) {
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS);
        String[] ifaces = addInterface ? new String[]{"java/io/Serializable"} : new String[0];
        cw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER, internalName, null, "java/lang/Object", ifaces);

        cw.visitField(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC | Opcodes.ACC_FINAL, "CONST", "I", null, constVal).visitEnd();
        cw.visitField(Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC, "INIT_VAL", "I", null, null).visitEnd();
        if (addExtraField) {
            cw.visitField(Opcodes.ACC_PRIVATE, "extra", "I", null, null).visitEnd();
        }

        // <clinit>
        MethodVisitor clinit = cw.visitMethod(Opcodes.ACC_STATIC, "<clinit>", "()V", null, null);
        clinit.visitCode();
        clinit.visitIntInsn(Opcodes.BIPUSH, changeClinit ? 42 : 7);
        clinit.visitFieldInsn(Opcodes.PUTSTATIC, internalName, "INIT_VAL", "I");
        clinit.visitInsn(Opcodes.RETURN);
        clinit.visitMaxs(0, 0);
        clinit.visitEnd();

        // <init>
        MethodVisitor init = cw.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        init.visitCode();
        Label l0 = new Label();
        init.visitLabel(l0);
        init.visitLineNumber(10, l0);
        init.visitVarInsn(Opcodes.ALOAD, 0);
        init.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        init.visitInsn(Opcodes.RETURN);
        init.visitMaxs(0, 0);
        init.visitEnd();

        // compute(int) -> x + addend
        MethodVisitor comp = cw.visitMethod(Opcodes.ACC_PUBLIC, "compute", "(I)I", null, null);
        comp.visitCode();
        Label c0 = new Label();
        comp.visitLabel(c0);
        comp.visitLineNumber(20, c0);
        comp.visitVarInsn(Opcodes.ILOAD, 1);
        comp.visitIntInsn(Opcodes.BIPUSH, addend);
        comp.visitInsn(Opcodes.IADD);
        comp.visitInsn(Opcodes.IRETURN);
        comp.visitMaxs(0, 0);
        comp.visitEnd();

        // unused()
        MethodVisitor unused = cw.visitMethod(Opcodes.ACC_PUBLIC, "unused", "()I", null, null);
        unused.visitCode();
        unused.visitInsn(Opcodes.ICONST_0);
        unused.visitInsn(Opcodes.IRETURN);
        unused.visitMaxs(0, 0);
        unused.visitEnd();

        if (includeExtraOrigHelper) {
            MethodVisitor syn = cw.visitMethod(
                    Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC | Opcodes.ACC_SYNTHETIC,
                    "lambda$unrelated$0", "()V", null, null);
            syn.visitCode();
            syn.visitInsn(Opcodes.RETURN);
            syn.visitMaxs(0, 0);
            syn.visitEnd();
        }
        if (addExtraMethod) {
            MethodVisitor ex = cw.visitMethod(Opcodes.ACC_PUBLIC, "extraMethod", "()V", null, null);
            ex.visitCode();
            ex.visitInsn(Opcodes.RETURN);
            ex.visitMaxs(0, 0);
            ex.visitEnd();
        }

        cw.visitEnd();
        return cw.toByteArray();
    }

    public enum SampleRarity {
        COMMON, RARE
    }

    @Test
    void spliceRemapsSyntheticLambdaByExactBodyMatch() throws Exception {
        byte[] loadedOrig = generateLambdaOwner("pkg/LamSample", "m_242677_", 1);
        byte[] cleanCompiled = generateLambdaOwner("pkg/LamSample", "lambda$run$0", 1);
        byte[] mutCompiled = generateLambdaOwner("pkg/LamSample", "lambda$run$0", 10);

        BytecodeUtils.SpliceResult res = BytecodeUtils.analyzeAndSplice(
                loadedOrig, cleanCompiled, mutCompiled, getClass().getClassLoader());
        assertTrue(res.eligible(), () -> "Expected eligible, got: " + res.reason());
        assertEquals(List.of("run(I)I"), res.changedMethods());

        Class<?> cls = defineBytes("pkg.LamSample", res.splicedBytes());
        Object inst = cls.getDeclaredConstructor().newInstance();
        // lambda adds 100, run adds 10 -> 5 + 100 + 10 = 115
        int r = (int) cls.getMethod("run", int.class).invoke(inst, 5);
        assertEquals(115, r);
    }

    @Test
    void spliceRemapsSyntheticSwitchMapFieldAndRejectsOrderMismatch() throws Exception {
        String enumInternal = SampleRarity.class.getName().replace('.', '/');
        byte[] origInner = generateSwitchInner("pkg/SwSample$1", "f_39024_", enumInternal, 1, 2);
        byte[] cleanInner = generateSwitchInner("pkg/SwSample$1", "$SwitchMap$Rarity", enumInternal, 1, 2);
        byte[] wrongOrderOrigInner = generateSwitchInner("pkg/SwSample$1", "f_39024_", enumInternal, 2, 1);

        byte[] loadedOrig = generateSwitchOuter("pkg/SwSample", "pkg/SwSample$1", "f_39024_", enumInternal, 10, 20);
        byte[] cleanOuter = generateSwitchOuter("pkg/SwSample", "pkg/SwSample$1", "$SwitchMap$Rarity", enumInternal, 10, 20);
        byte[] mutOuter = generateSwitchOuter("pkg/SwSample", "pkg/SwSample$1", "$SwitchMap$Rarity", enumInternal, 100, 200);

        // Matching enum-to-case mapping succeeds and rewrites $SwitchMap$Rarity -> f_39024_
        BytecodeUtils.SpliceResult okRes = BytecodeUtils.analyzeAndSplice(
                loadedOrig, cleanOuter, mutOuter, getClass().getClassLoader(),
                java.util.Map.of("pkg/SwSample$1", cleanInner),
                java.util.Map.of("pkg/SwSample$1", origInner));
        assertTrue(okRes.eligible(), () -> "Expected eligible, got: " + okRes.reason());

        ClassLoader loader = new ClassLoader(BytecodeUtilsTest.class.getClassLoader()) {
            final Class<?> innerCls = defineClass("pkg.SwSample$1", origInner, 0, origInner.length);
            final Class<?> outerCls = defineClass("pkg.SwSample", okRes.splicedBytes(), 0, okRes.splicedBytes().length);

            @Override
            protected Class<?> findClass(String name) throws ClassNotFoundException {
                if ("pkg.SwSample$1".equals(name)) return innerCls;
                if ("pkg.SwSample".equals(name)) return outerCls;
                return super.findClass(name);
            }
        };
        Class<?> outerCls = loader.loadClass("pkg.SwSample");
        Object inst = outerCls.getDeclaredConstructor().newInstance();
        assertEquals(100, (int) outerCls.getMethod("score", SampleRarity.class).invoke(inst, SampleRarity.COMMON));
        assertEquals(200, (int) outerCls.getMethod("score", SampleRarity.class).invoke(inst, SampleRarity.RARE));

        // Swapped case order in origInner MUST be rejected to prevent wrong switch branch
        BytecodeUtils.SpliceResult badRes = BytecodeUtils.analyzeAndSplice(
                loadedOrig, cleanOuter, mutOuter, getClass().getClassLoader(),
                java.util.Map.of("pkg/SwSample$1", cleanInner),
                java.util.Map.of("pkg/SwSample$1", wrongOrderOrigInner));
        assertFalse(badRes.eligible(), "Mismatched switch map case order must be rejected");
    }

    private static byte[] generateLambdaOwner(String internalName, String lambdaName, int extraAdd) {
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS);
        cw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER, internalName, null, "java/lang/Object", null);

        MethodVisitor init = cw.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        init.visitCode();
        init.visitVarInsn(Opcodes.ALOAD, 0);
        init.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        init.visitInsn(Opcodes.RETURN);
        init.visitMaxs(0, 0);
        init.visitEnd();

        MethodVisitor run = cw.visitMethod(Opcodes.ACC_PUBLIC, "run", "(I)I", null, null);
        run.visitCode();
        org.objectweb.asm.Handle metafactory = new org.objectweb.asm.Handle(
                Opcodes.H_INVOKESTATIC, "java/lang/invoke/LambdaMetafactory", "metafactory",
                "(Ljava/lang/invoke/MethodHandles$Lookup;Ljava/lang/String;Ljava/lang/invoke/MethodType;"
                        + "Ljava/lang/invoke/MethodType;Ljava/lang/invoke/MethodHandle;Ljava/lang/invoke/MethodType;)"
                        + "Ljava/lang/invoke/CallSite;", false);
        org.objectweb.asm.Handle impl = new org.objectweb.asm.Handle(
                Opcodes.H_INVOKESTATIC, internalName, lambdaName, "(I)I", false);
        run.visitInvokeDynamicInsn("applyAsInt", "()Ljava/util/function/IntUnaryOperator;", metafactory,
                org.objectweb.asm.Type.getMethodType("(I)I"), impl, org.objectweb.asm.Type.getMethodType("(I)I"));
        run.visitVarInsn(Opcodes.ILOAD, 1);
        run.visitMethodInsn(Opcodes.INVOKEINTERFACE, "java/util/function/IntUnaryOperator", "applyAsInt", "(I)I", true);
        run.visitIntInsn(Opcodes.BIPUSH, extraAdd);
        run.visitInsn(Opcodes.IADD);
        run.visitInsn(Opcodes.IRETURN);
        run.visitMaxs(0, 0);
        run.visitEnd();

        MethodVisitor lam = cw.visitMethod(
                Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC | Opcodes.ACC_SYNTHETIC, lambdaName, "(I)I", null, null);
        lam.visitCode();
        lam.visitVarInsn(Opcodes.ILOAD, 0);
        lam.visitIntInsn(Opcodes.BIPUSH, 100);
        lam.visitInsn(Opcodes.IADD);
        lam.visitInsn(Opcodes.IRETURN);
        lam.visitMaxs(0, 0);
        lam.visitEnd();

        cw.visitEnd();
        return cw.toByteArray();
    }

    private static byte[] generateSwitchInner(String innerName, String fieldName, String enumInternal,
                                              int commonCase, int rareCase) {
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS);
        cw.visit(Opcodes.V17, Opcodes.ACC_SYNTHETIC | Opcodes.ACC_SUPER, innerName, null, "java/lang/Object", null);
        cw.visitField(Opcodes.ACC_STATIC | Opcodes.ACC_FINAL | Opcodes.ACC_SYNTHETIC, fieldName, "[I", null, null).visitEnd();

        MethodVisitor clinit = cw.visitMethod(Opcodes.ACC_STATIC, "<clinit>", "()V", null, null);
        clinit.visitCode();
        clinit.visitMethodInsn(Opcodes.INVOKESTATIC, enumInternal, "values", "()[L" + enumInternal + ";", false);
        clinit.visitInsn(Opcodes.ARRAYLENGTH);
        clinit.visitIntInsn(Opcodes.NEWARRAY, Opcodes.T_INT);
        clinit.visitFieldInsn(Opcodes.PUTSTATIC, innerName, fieldName, "[I");

        clinit.visitFieldInsn(Opcodes.GETSTATIC, innerName, fieldName, "[I");
        clinit.visitFieldInsn(Opcodes.GETSTATIC, enumInternal, "COMMON", "L" + enumInternal + ";");
        clinit.visitMethodInsn(Opcodes.INVOKEVIRTUAL, enumInternal, "ordinal", "()I", false);
        clinit.visitIntInsn(Opcodes.BIPUSH, commonCase);
        clinit.visitInsn(Opcodes.IASTORE);

        clinit.visitFieldInsn(Opcodes.GETSTATIC, innerName, fieldName, "[I");
        clinit.visitFieldInsn(Opcodes.GETSTATIC, enumInternal, "RARE", "L" + enumInternal + ";");
        clinit.visitMethodInsn(Opcodes.INVOKEVIRTUAL, enumInternal, "ordinal", "()I", false);
        clinit.visitIntInsn(Opcodes.BIPUSH, rareCase);
        clinit.visitInsn(Opcodes.IASTORE);

        clinit.visitInsn(Opcodes.RETURN);
        clinit.visitMaxs(0, 0);
        clinit.visitEnd();
        cw.visitEnd();
        return cw.toByteArray();
    }

    private static byte[] generateSwitchOuter(String outerName, String innerName, String fieldName,
                                              String enumInternal, int commonRet, int rareRet) {
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS);
        cw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER, outerName, null, "java/lang/Object", null);

        MethodVisitor init = cw.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        init.visitCode();
        init.visitVarInsn(Opcodes.ALOAD, 0);
        init.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        init.visitInsn(Opcodes.RETURN);
        init.visitMaxs(0, 0);
        init.visitEnd();

        MethodVisitor score = cw.visitMethod(Opcodes.ACC_PUBLIC, "score", "(L" + enumInternal + ";)I", null, null);
        score.visitCode();
        Label l1 = new Label();
        Label l2 = new Label();
        Label lDef = new Label();
        score.visitFieldInsn(Opcodes.GETSTATIC, innerName, fieldName, "[I");
        score.visitVarInsn(Opcodes.ALOAD, 1);
        score.visitMethodInsn(Opcodes.INVOKEVIRTUAL, enumInternal, "ordinal", "()I", false);
        score.visitInsn(Opcodes.IALOAD);
        score.visitTableSwitchInsn(1, 2, lDef, l1, l2);
        score.visitLabel(l1);
        score.visitIntInsn(Opcodes.SIPUSH, commonRet);
        score.visitInsn(Opcodes.IRETURN);
        score.visitLabel(l2);
        score.visitIntInsn(Opcodes.SIPUSH, rareRet);
        score.visitInsn(Opcodes.IRETURN);
        score.visitLabel(lDef);
        score.visitInsn(Opcodes.ICONST_0);
        score.visitInsn(Opcodes.IRETURN);
        score.visitMaxs(0, 0);
        score.visitEnd();
        cw.visitEnd();
        return cw.toByteArray();
    }
}
