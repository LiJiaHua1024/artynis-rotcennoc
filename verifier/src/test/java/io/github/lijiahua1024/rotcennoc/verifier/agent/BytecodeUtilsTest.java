package io.github.lijiahua1024.rotcennoc.verifier.agent;

import io.github.lijiahua1024.rotcennoc.verifier.agent.boot.CoverageRuntime;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Label;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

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
}
