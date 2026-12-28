package io.github.lijiahua1024.rotcennoc.kernel.patch;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

import java.io.IOException;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Unit tests for D28 structural class collision merging ({@link ForgePackageCollisionMerger}).
 */
class ForgePackageCollisionMergerTest {
    private static final String ENTITY_INTERNAL = "net/minecraftforge/testd28/SyntheticEntity";
    private static final String ADDITIVE_INTERNAL = "net/minecraftforge/testd28/SyntheticAdditive";
    private static final String SUPER_MISMATCH_INTERNAL = "net/minecraftforge/testd28/BadSuper";

    @Test
    void mergesDualOriginEntityAndAdditiveInterface(@TempDir Path tempDir) throws Exception {
        byte[] forgeEntity = buildEntityClass(true);
        byte[] fabricEntity = buildEntityClass(false);

        byte[] forgeAdditive = buildAdditiveClass(false);
        byte[] fabricAdditive = buildAdditiveClass(true);

        Path forgeJar = tempDir.resolve("forge-synthetic.jar");
        writeJar(forgeJar, Map.of(
                ENTITY_INTERNAL + ".class", forgeEntity,
                ADDITIVE_INTERNAL + ".class", forgeAdditive
        ));

        Map<String, byte[]> merged = ForgePackageCollisionMerger.merge(
                Map.of(
                        ENTITY_INTERNAL, fabricEntity,
                        ADDITIVE_INTERNAL, fabricAdditive
                ),
                List.of(forgeJar),
                getClass().getClassLoader()
        );

        String entityDot = ENTITY_INTERNAL.replace('/', '.');
        String additiveDot = ADDITIVE_INTERNAL.replace('/', '.');
        assertTrue(merged.containsKey(entityDot));
        assertTrue(merged.containsKey(additiveDot));

        InMemoryClassLoader cl = new InMemoryClassLoader(merged, getClass().getClassLoader());
        Class<?> entityCls = cl.loadClass(entityDot);
        Constructor<?> forgeCtor = entityCls.getConstructor(Integer.class);
        Constructor<?> fabricCtor = entityCls.getConstructor(String.class);
        Method getLabel = entityCls.getMethod("getLabel");
        Method forgeOnly = entityCls.getMethod("forgeOnly");

        Object forgeInst = forgeCtor.newInstance(42);
        Object fabricInst = fabricCtor.newInstance("fab_ok");
        assertEquals("forge:42", getLabel.invoke(forgeInst));
        assertEquals("fabric:fab_ok", getLabel.invoke(fabricInst));
        assertEquals(42, forgeOnly.invoke(forgeInst));

        Class<?> additiveCls = cl.loadClass(additiveDot);
        Object addInst = additiveCls.getConstructor().newInstance();
        assertInstanceOf(CharSequence.class, addInst);
        assertEquals(3, ((CharSequence) addInst).length());
    }

    @Test
    void rejectsIncompatibleSuperclass(@TempDir Path tempDir) throws Exception {
        byte[] forgeBad = buildEmptyClass(SUPER_MISMATCH_INTERNAL, "java/lang/Object");
        byte[] fabricBad = buildEmptyClass(SUPER_MISMATCH_INTERNAL, "java/lang/RuntimeException");
        Path forgeJar = tempDir.resolve("forge-bad.jar");
        writeJar(forgeJar, Map.of(SUPER_MISMATCH_INTERNAL + ".class", forgeBad));

        assertThrows(IllegalStateException.class, () -> ForgePackageCollisionMerger.merge(
                Map.of(SUPER_MISMATCH_INTERNAL, fabricBad),
                List.of(forgeJar),
                getClass().getClassLoader()
        ));
    }

    private static byte[] buildEntityClass(boolean isForge) {
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_FRAMES);
        cw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, ENTITY_INTERNAL, null, "java/lang/Object", null);
        if (isForge) {
            cw.visitField(Opcodes.ACC_PRIVATE | Opcodes.ACC_FINAL, "num", "Ljava/lang/Integer;", null, null).visitEnd();

            MethodVisitor ctor = cw.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "(Ljava/lang/Integer;)V", null, null);
            ctor.visitCode();
            ctor.visitVarInsn(Opcodes.ALOAD, 0);
            ctor.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
            ctor.visitVarInsn(Opcodes.ALOAD, 0);
            ctor.visitVarInsn(Opcodes.ALOAD, 1);
            ctor.visitFieldInsn(Opcodes.PUTFIELD, ENTITY_INTERNAL, "num", "Ljava/lang/Integer;");
            ctor.visitInsn(Opcodes.RETURN);
            ctor.visitMaxs(0, 0);
            ctor.visitEnd();

            MethodVisitor getLabel = cw.visitMethod(Opcodes.ACC_PUBLIC, "getLabel", "()Ljava/lang/String;", null, null);
            getLabel.visitCode();
            getLabel.visitLdcInsn("forge:");
            getLabel.visitVarInsn(Opcodes.ALOAD, 0);
            getLabel.visitFieldInsn(Opcodes.GETFIELD, ENTITY_INTERNAL, "num", "Ljava/lang/Integer;");
            getLabel.visitMethodInsn(Opcodes.INVOKESTATIC, "java/lang/String", "valueOf", "(Ljava/lang/Object;)Ljava/lang/String;", false);
            getLabel.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/String", "concat", "(Ljava/lang/String;)Ljava/lang/String;", false);
            getLabel.visitInsn(Opcodes.ARETURN);
            getLabel.visitMaxs(0, 0);
            getLabel.visitEnd();

            MethodVisitor forgeOnly = cw.visitMethod(Opcodes.ACC_PUBLIC, "forgeOnly", "()I", null, null);
            forgeOnly.visitCode();
            forgeOnly.visitVarInsn(Opcodes.ALOAD, 0);
            forgeOnly.visitFieldInsn(Opcodes.GETFIELD, ENTITY_INTERNAL, "num", "Ljava/lang/Integer;");
            forgeOnly.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/Integer", "intValue", "()I", false);
            forgeOnly.visitInsn(Opcodes.IRETURN);
            forgeOnly.visitMaxs(0, 0);
            forgeOnly.visitEnd();
        } else {
            cw.visitField(Opcodes.ACC_PRIVATE | Opcodes.ACC_FINAL, "tag", "Ljava/lang/String;", null, null).visitEnd();

            MethodVisitor ctor = cw.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "(Ljava/lang/String;)V", null, null);
            ctor.visitCode();
            ctor.visitVarInsn(Opcodes.ALOAD, 0);
            ctor.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
            ctor.visitVarInsn(Opcodes.ALOAD, 0);
            ctor.visitVarInsn(Opcodes.ALOAD, 1);
            ctor.visitFieldInsn(Opcodes.PUTFIELD, ENTITY_INTERNAL, "tag", "Ljava/lang/String;");
            ctor.visitInsn(Opcodes.RETURN);
            ctor.visitMaxs(0, 0);
            ctor.visitEnd();

            MethodVisitor getLabel = cw.visitMethod(Opcodes.ACC_PUBLIC, "getLabel", "()Ljava/lang/String;", null, null);
            getLabel.visitCode();
            getLabel.visitLdcInsn("fabric:");
            getLabel.visitVarInsn(Opcodes.ALOAD, 0);
            getLabel.visitFieldInsn(Opcodes.GETFIELD, ENTITY_INTERNAL, "tag", "Ljava/lang/String;");
            getLabel.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/String", "concat", "(Ljava/lang/String;)Ljava/lang/String;", false);
            getLabel.visitInsn(Opcodes.ARETURN);
            getLabel.visitMaxs(0, 0);
            getLabel.visitEnd();
        }
        cw.visitEnd();
        return cw.toByteArray();
    }

    private static byte[] buildAdditiveClass(boolean withExtraIface) {
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_FRAMES);
        String[] ifaces = withExtraIface ? new String[]{"java/lang/CharSequence"} : null;
        cw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, ADDITIVE_INTERNAL, null, "java/lang/Object", ifaces);

        MethodVisitor ctor = cw.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        ctor.visitCode();
        ctor.visitVarInsn(Opcodes.ALOAD, 0);
        ctor.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        ctor.visitInsn(Opcodes.RETURN);
        ctor.visitMaxs(0, 0);
        ctor.visitEnd();

        if (withExtraIface) {
            MethodVisitor len = cw.visitMethod(Opcodes.ACC_PUBLIC, "length", "()I", null, null);
            len.visitCode();
            len.visitInsn(Opcodes.ICONST_3);
            len.visitInsn(Opcodes.IRETURN);
            len.visitMaxs(0, 0);
            len.visitEnd();

            MethodVisitor ch = cw.visitMethod(Opcodes.ACC_PUBLIC, "charAt", "(I)C", null, null);
            ch.visitCode();
            ch.visitIntInsn(Opcodes.BIPUSH, 'a');
            ch.visitInsn(Opcodes.IRETURN);
            ch.visitMaxs(0, 0);
            ch.visitEnd();

            MethodVisitor sub = cw.visitMethod(Opcodes.ACC_PUBLIC, "subSequence", "(II)Ljava/lang/CharSequence;", null, null);
            sub.visitCode();
            sub.visitLdcInsn("aaa");
            sub.visitInsn(Opcodes.ARETURN);
            sub.visitMaxs(0, 0);
            sub.visitEnd();
        }
        cw.visitEnd();
        return cw.toByteArray();
    }

    private static byte[] buildEmptyClass(String internal, String superName) {
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_FRAMES);
        cw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, internal, null, superName, null);
        MethodVisitor ctor = cw.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        ctor.visitCode();
        ctor.visitVarInsn(Opcodes.ALOAD, 0);
        ctor.visitMethodInsn(Opcodes.INVOKESPECIAL, superName, "<init>", "()V", false);
        ctor.visitInsn(Opcodes.RETURN);
        ctor.visitMaxs(0, 0);
        ctor.visitEnd();
        cw.visitEnd();
        return cw.toByteArray();
    }

    private static void writeJar(Path path, Map<String, byte[]> entries) throws IOException {
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(path))) {
            for (Map.Entry<String, byte[]> e : entries.entrySet()) {
                zos.putNextEntry(new ZipEntry(e.getKey()));
                zos.write(e.getValue());
                zos.closeEntry();
            }
        }
    }

    private static final class InMemoryClassLoader extends ClassLoader {
        private final Map<String, byte[]> classes;

        InMemoryClassLoader(Map<String, byte[]> classes, ClassLoader parent) {
            super(parent);
            this.classes = classes;
        }

        @Override
        protected Class<?> findClass(String name) throws ClassNotFoundException {
            byte[] bytes = classes.get(name);
            if (bytes != null) {
                return defineClass(name, bytes, 0, bytes.length);
            }
            return super.findClass(name);
        }
    }
}
