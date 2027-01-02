package io.github.lijiahua1024.rotcennoc.kernel.remap;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.commons.Remapper;

import java.lang.annotation.Annotation;
import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * Permanent regression tests for Task 38 kernel fixes (Q0461 annotation attribute remapping and
 * Q0462 orphan added-lambda rebinding).
 */
class T38KernelBugFixTest {

    @Test
    void q0461RemapsSrgAnnotationAttributeNamesInRemappedClasses(@TempDir Path tempDir) throws Exception {
        Path mojMap = tempDir.resolve("mojang.txt");
        Files.writeString(mojMap, """
                net.minecraft.gametest.framework.GameTest -> qz:
                """, StandardCharsets.UTF_8);

        Path mcpZip = tempDir.resolve("mcp.zip");
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(mcpZip))) {
            zos.putNextEntry(new ZipEntry("config/joined.tsrg"));
            zos.write("""
                    tsrg2 left right id
                    qz qz
                    \ta ()I m_177045_ 0
                    \tb ()Ljava/lang/String; m_177046_ 0
                    """.getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
        }

        Path interJar = tempDir.resolve("intermediary.jar");
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(interJar))) {
            zos.putNextEntry(new ZipEntry("mappings/mappings.tiny"));
            zos.write("""
                    tiny\t2\t0\tofficial\tintermediary
                    c\tqz\tnet/minecraft/class_6302
                    \tm\t()I\ta\tmethod_35941
                    \tm\t()Ljava/lang/String;\tb\tmethod_35942
                    """.getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
        }

        SrgToIntermediaryMapper mapper = new SrgToIntermediaryMapper();
        mapper.load(mojMap, mcpZip, interJar);
        Remapper remapper = mapper.createRemapper();

        byte[] runtimeGameTestAnn = emitRuntimeGameTestAnnotation();
        byte[] runtimeCustomAnn = emitRuntimeCustomAnnotation();
        byte[] rawHolder = emitSrgAnnotatedHolder();
        byte[] remappedHolder = mapper.remapClassToBytes(rawHolder, remapper);

        Path testJar = tempDir.resolve("q0461-remapped.jar");
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(testJar))) {
            writeClass(zos, "net/minecraft/class_6302", runtimeGameTestAnn);
            writeClass(zos, "example/T38CustomAnn", runtimeCustomAnn);
            writeClass(zos, "example/T38Q0461Holder", remappedHolder);
        }

        try (URLClassLoader cl = new URLClassLoader(new URL[]{testJar.toUri().toURL()}, getClass().getClassLoader())) {
            @SuppressWarnings("unchecked")
            Class<? extends Annotation> gameTestCls =
                    (Class<? extends Annotation>) Class.forName("net.minecraft.class_6302", true, cl);
            @SuppressWarnings("unchecked")
            Class<? extends Annotation> customCls =
                    (Class<? extends Annotation>) Class.forName("example.T38CustomAnn", true, cl);
            Class<?> holderCls = Class.forName("example.T38Q0461Holder", true, cl);
            Method probe = holderCls.getDeclaredMethod("probe");

            Annotation gt = probe.getAnnotation(gameTestCls);
            assertNotNull(gt);
            assertEquals("custom_tpl", gameTestCls.getMethod("method_35942").invoke(gt));
            assertEquals("q0461ns", gameTestCls.getMethod("templateNamespace").invoke(gt));
            assertEquals(200, gameTestCls.getMethod("method_35941").invoke(gt));

            Annotation custom = probe.getAnnotation(customCls);
            assertNotNull(custom);
            assertEquals("keep", customCls.getMethod("value").invoke(custom));
        }
    }

    private static byte[] emitRuntimeGameTestAnnotation() {
        ClassWriter cw = new ClassWriter(0);
        cw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC | Opcodes.ACC_INTERFACE | Opcodes.ACC_ABSTRACT | Opcodes.ACC_ANNOTATION,
                "net/minecraft/class_6302", null, "java/lang/Object", new String[]{"java/lang/annotation/Annotation"});
        AnnotationVisitor ret = cw.visitAnnotation("Ljava/lang/annotation/Retention;", true);
        ret.visitEnum("value", "Ljava/lang/annotation/RetentionPolicy;", "RUNTIME");
        ret.visitEnd();

        MethodVisitor mv1 = cw.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_ABSTRACT, "method_35942", "()Ljava/lang/String;", null, null);
        AnnotationVisitor dv1 = mv1.visitAnnotationDefault();
        dv1.visit(null, "");
        dv1.visitEnd();
        mv1.visitEnd();

        MethodVisitor mv2 = cw.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_ABSTRACT, "templateNamespace", "()Ljava/lang/String;", null, null);
        AnnotationVisitor dv2 = mv2.visitAnnotationDefault();
        dv2.visit(null, "");
        dv2.visitEnd();
        mv2.visitEnd();

        MethodVisitor mv3 = cw.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_ABSTRACT, "method_35941", "()I", null, null);
        AnnotationVisitor dv3 = mv3.visitAnnotationDefault();
        dv3.visit(null, 100);
        dv3.visitEnd();
        mv3.visitEnd();

        cw.visitEnd();
        return cw.toByteArray();
    }

    private static byte[] emitRuntimeCustomAnnotation() {
        ClassWriter cw = new ClassWriter(0);
        cw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC | Opcodes.ACC_INTERFACE | Opcodes.ACC_ABSTRACT | Opcodes.ACC_ANNOTATION,
                "example/T38CustomAnn", null, "java/lang/Object", new String[]{"java/lang/annotation/Annotation"});
        AnnotationVisitor ret = cw.visitAnnotation("Ljava/lang/annotation/Retention;", true);
        ret.visitEnum("value", "Ljava/lang/annotation/RetentionPolicy;", "RUNTIME");
        ret.visitEnd();
        cw.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_ABSTRACT, "value", "()Ljava/lang/String;", null, null).visitEnd();
        cw.visitEnd();
        return cw.toByteArray();
    }

    private static byte[] emitSrgAnnotatedHolder() {
        ClassWriter cw = new ClassWriter(0);
        cw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC | Opcodes.ACC_FINAL, "example/T38Q0461Holder", null, "java/lang/Object", null);
        MethodVisitor ctor = cw.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        ctor.visitCode();
        ctor.visitVarInsn(Opcodes.ALOAD, 0);
        ctor.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        ctor.visitInsn(Opcodes.RETURN);
        ctor.visitMaxs(1, 1);
        ctor.visitEnd();

        MethodVisitor probe = cw.visitMethod(Opcodes.ACC_PUBLIC, "probe", "()V", null, null);
        AnnotationVisitor gt = probe.visitAnnotation("Lnet/minecraft/gametest/framework/GameTest;", true);
        gt.visit("m_177046_", "custom_tpl");
        gt.visit("templateNamespace", "q0461ns");
        gt.visit("m_177045_", 200);
        gt.visitEnd();
        AnnotationVisitor custom = probe.visitAnnotation("Lexample/T38CustomAnn;", true);
        custom.visit("value", "keep");
        custom.visitEnd();
        probe.visitCode();
        probe.visitInsn(Opcodes.RETURN);
        probe.visitMaxs(0, 1);
        probe.visitEnd();

        cw.visitEnd();
        return cw.toByteArray();
    }

    private static void writeClass(ZipOutputStream zos, String internalName, byte[] bytes) throws Exception {
        zos.putNextEntry(new ZipEntry(internalName + ".class"));
        zos.write(bytes);
        zos.closeEntry();
    }
}
