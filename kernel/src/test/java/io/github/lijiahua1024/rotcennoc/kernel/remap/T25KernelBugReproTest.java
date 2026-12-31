package io.github.lijiahua1024.rotcennoc.kernel.remap;

import io.github.lijiahua1024.rotcennoc.kernel.patch.FmlBytecodeTransforms;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.commons.Remapper;

import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * Reproducing unit tests for the two read-only kernel bugs discovered by Task 25 Criterion 1
 * exhaustive name-mapping verification (D23; kernel/src/main/ is read-only in Task 25).
 *
 * <p>Run with {@code ARTYNIS_T25_REPRO_BUGS=1 ./gradlew :kernel:test --tests "*T25KernelBugReproTest*"}
 * to reproduce both failures against unmodified {@code kernel/src/main/}. Once fixed in a kernel
 * task, remove {@code @EnabledIfEnvironmentVariable} so these tests remain permanent guards.
 */
@EnabledIfEnvironmentVariable(named = "ARTYNIS_T25_REPRO_BUGS", matches = "1")
class T25KernelBugReproTest {

    /**
     * T25-BUG-1: 188 SRG method IDs (1,566 owner-method rows; 1,378 non-winning rows) map to
     * multiple distinct Fabric Intermediary method names across covariant/generic subclasses
     * (e.g. {@code m_7214_} -> {@code method_27854} on {@code SimpleCriterionTrigger} vs
     * {@code method_854} on {@code BredAnimalsTrigger}). {@code ForgeModRemapper} rewrites LDC
     * {@code "m_7214_"} and {@code Class.getDeclaredMethod} without owner context via
     * {@code SrgToIntermediaryMapper#uniqueSrgMethodToInter}, causing {@code NoSuchMethodException}
     * on the non-winning owner class.
     */
    @Test
    void t25ReproBug1CovariantSrgMethodReflectionCollision(@TempDir Path tempDir) throws Exception {
        System.setProperty("artynis.cache.dir", tempDir.resolve("cache").toString());

        Path mojMap = tempDir.resolve("mojang.txt");
        Files.writeString(mojMap, """
                net.minecraft.advancements.critereon.SimpleCriterionTrigger -> ar:
                net.minecraft.advancements.critereon.BredAnimalsTrigger -> au:
                net.minecraft.advancements.critereon.BredAnimalsTrigger$TriggerInstance -> au$a:
                """, StandardCharsets.UTF_8);

        Path mcpZip = tempDir.resolve("mcp.zip");
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(mcpZip))) {
            zos.putNextEntry(new ZipEntry("config/joined.tsrg"));
            zos.write("""
                    tsrg2 left right id
                    ar ar
                    \ta (Ljava/lang/String;)Ljava/lang/Object; m_7214_ 0
                    au au
                    \tb (Ljava/lang/String;)Lau$a; m_7214_ 0
                    au$a au$a
                    """.getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
        }

        Path interJar = tempDir.resolve("intermediary.jar");
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(interJar))) {
            zos.putNextEntry(new ZipEntry("mappings/mappings.tiny"));
            zos.write("""
                    tiny\t2\t0\tofficial\tintermediary
                    c\tar\tnet/minecraft/class_4558
                    \tm\t(Ljava/lang/String;)Ljava/lang/Object;\ta\tmethod_27854
                    c\tau\tnet/minecraft/class_196
                    \tm\t(Ljava/lang/String;)Lau$a;\tb\tmethod_854
                    c\tau$a\tnet/minecraft/class_196$class_197
                    """.getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
        }

        SrgToIntermediaryMapper mapper = new SrgToIntermediaryMapper();
        mapper.load(mojMap, mcpZip, interJar);
        ArtynisReflectionBridge.init(mapper);
        Remapper remapper = mapper.createRemapper();

        // Build synthetic runtime Intermediary target classes + synthetic Forge mod calling getDeclaredMethod("m_7214_", String.class)
        Path runtimeTargetsJar = tempDir.resolve("runtime-targets.jar");
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(runtimeTargetsJar))) {
            writeClassEntry(zos, "net/minecraft/class_4558", emitTargetClass(
                    "net/minecraft/class_4558", "java/lang/Object", "method_27854", "(Ljava/lang/String;)Ljava/lang/Object;"));
            writeClassEntry(zos, "net/minecraft/class_196$class_197", emitTargetClass(
                    "net/minecraft/class_196$class_197", "java/lang/Object", "noop", "(Ljava/lang/String;)Ljava/lang/Object;"));
            writeClassEntry(zos, "net/minecraft/class_196", emitTargetClass(
                    "net/minecraft/class_196", "net/minecraft/class_4558", "method_854", "(Ljava/lang/String;)Lnet/minecraft/class_196$class_197;"));
        }

        Path rawModJar = tempDir.resolve("t25-covariant-mod.jar");
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(rawModJar))) {
            writeClassEntry(zos, "com/example/t25/T25ReflectionCaller", emitReflectionCaller());
        }

        ForgeModRemapper.RemapSummary summary = ForgeModRemapper.remapJar(
                rawModJar,
                ForgeModRemapperTestHash.sha256(rawModJar),
                List.of(),
                "t25-bug1",
                mapper,
                remapper,
                new FmlBytecodeTransforms(),
                new HashMap<>(),
                new HashMap<>(),
                Map.of(),
                T25KernelBugReproTest.class.getClassLoader()
        );

        try (URLClassLoader cl = new URLClassLoader(
                new URL[]{runtimeTargetsJar.toUri().toURL(), summary.remappedJarPath().toUri().toURL()},
                T25KernelBugReproTest.class.getClassLoader())) {
            Class<?> caller = Class.forName("com.example.t25.T25ReflectionCaller", true, cl);
            Method probe = caller.getMethod("probeBothDeclaredMethods");
            String result = (String) probe.invoke(null);
            assertEquals("method_27854|method_854", result);
        }
    }

    /**
     * T25-BUG-2: {@code SrgToIntermediaryMapper#mapClass} disambiguates Forge-only inner classes whose
     * numeric suffix collides with an existing Intermediary inner class by inserting
     * {@code "$artynisForge"} (e.g. {@code net/minecraft/Util$3} -> {@code net/minecraft/class_156$artynisForge$3}),
     * but {@code SrgToIntermediaryMapper#interToMoj} fails to strip {@code "$artynisForge"} and returns
     * {@code net/minecraft/Util$artynisForge$3}.
     */
    @Test
    void t25ReproBug2ArtynisForgeInnerClassInterToMojRoundTrip(@TempDir Path tempDir) throws IOException {
        Path mojMap = tempDir.resolve("mojang.txt");
        Files.writeString(mojMap, """
                net.minecraft.Util -> a:
                net.minecraft.Util$SomeVanillaAnon -> a$3:
                """, StandardCharsets.UTF_8);

        Path mcpZip = tempDir.resolve("mcp.zip");
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(mcpZip))) {
            zos.putNextEntry(new ZipEntry("config/joined.tsrg"));
            zos.write("tsrg2 left right id\na a\na$3 a$3\n".getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
        }

        Path interJar = tempDir.resolve("intermediary.jar");
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(interJar))) {
            zos.putNextEntry(new ZipEntry("mappings/mappings.tiny"));
            zos.write("""
                    tiny\t2\t0\tofficial\tintermediary
                    c\ta\tnet/minecraft/class_156
                    c\ta$3\tnet/minecraft/class_156$3
                    """.getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
        }

        SrgToIntermediaryMapper mapper = new SrgToIntermediaryMapper();
        mapper.load(mojMap, mcpZip, interJar);

        String forgeAddedInnerMoj = "net/minecraft/Util$3";
        String mappedInter = mapper.mapClass(forgeAddedInnerMoj);
        assertNotNull(mappedInter);
        assertEquals("net/minecraft/class_156$artynisForge$3", mappedInter);
        assertEquals(forgeAddedInnerMoj, mapper.interToMoj(mappedInter));
    }

    private static void writeClassEntry(ZipOutputStream zos, String internalName, byte[] bytes) throws IOException {
        zos.putNextEntry(new ZipEntry(internalName + ".class"));
        zos.write(bytes);
        zos.closeEntry();
    }

    private static byte[] emitTargetClass(String internalName, String superName, String methodName, String methodDesc) {
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        cw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, internalName, null, superName, null);
        MethodVisitor init = cw.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        init.visitCode();
        init.visitVarInsn(Opcodes.ALOAD, 0);
        init.visitMethodInsn(Opcodes.INVOKESPECIAL, superName, "<init>", "()V", false);
        init.visitInsn(Opcodes.RETURN);
        init.visitMaxs(0, 0);
        init.visitEnd();

        MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PUBLIC, methodName, methodDesc, null, null);
        mv.visitCode();
        mv.visitInsn(Opcodes.ACONST_NULL);
        mv.visitInsn(Opcodes.ARETURN);
        mv.visitMaxs(0, 0);
        mv.visitEnd();
        cw.visitEnd();
        return cw.toByteArray();
    }

    private static byte[] emitReflectionCaller() {
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_MAXS | ClassWriter.COMPUTE_FRAMES);
        cw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, "com/example/t25/T25ReflectionCaller", null, "java/lang/Object", null);

        MethodVisitor mv = cw.visitMethod(
                Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC,
                "probeBothDeclaredMethods",
                "()Ljava/lang/String;",
                null,
                new String[]{"java/lang/Exception"}
        );
        mv.visitCode();
        // Method m1 = SimpleCriterionTrigger.class.getDeclaredMethod("m_7214_", String.class);
        mv.visitLdcInsn(Type.getObjectType("net/minecraft/advancements/critereon/SimpleCriterionTrigger"));
        mv.visitLdcInsn("m_7214_");
        mv.visitInsn(Opcodes.ICONST_1);
        mv.visitTypeInsn(Opcodes.ANEWARRAY, "java/lang/Class");
        mv.visitInsn(Opcodes.DUP);
        mv.visitInsn(Opcodes.ICONST_0);
        mv.visitLdcInsn(Type.getObjectType("java/lang/String"));
        mv.visitInsn(Opcodes.AASTORE);
        mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/Class", "getDeclaredMethod",
                "(Ljava/lang/String;[Ljava/lang/Class;)Ljava/lang/reflect/Method;", false);
        mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/reflect/Method", "getName", "()Ljava/lang/String;", false);
        mv.visitVarInsn(Opcodes.ASTORE, 0);

        // Method m2 = BredAnimalsTrigger.class.getDeclaredMethod("m_7214_", String.class);
        mv.visitLdcInsn(Type.getObjectType("net/minecraft/advancements/critereon/BredAnimalsTrigger"));
        mv.visitLdcInsn("m_7214_");
        mv.visitInsn(Opcodes.ICONST_1);
        mv.visitTypeInsn(Opcodes.ANEWARRAY, "java/lang/Class");
        mv.visitInsn(Opcodes.DUP);
        mv.visitInsn(Opcodes.ICONST_0);
        mv.visitLdcInsn(Type.getObjectType("java/lang/String"));
        mv.visitInsn(Opcodes.AASTORE);
        mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/Class", "getDeclaredMethod",
                "(Ljava/lang/String;[Ljava/lang/Class;)Ljava/lang/reflect/Method;", false);
        mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/reflect/Method", "getName", "()Ljava/lang/String;", false);
        mv.visitVarInsn(Opcodes.ASTORE, 1);

        // return m1 + "|" + m2
        mv.visitTypeInsn(Opcodes.NEW, "java/lang/StringBuilder");
        mv.visitInsn(Opcodes.DUP);
        mv.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/StringBuilder", "<init>", "()V", false);
        mv.visitVarInsn(Opcodes.ALOAD, 0);
        mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/StringBuilder", "append", "(Ljava/lang/String;)Ljava/lang/StringBuilder;", false);
        mv.visitLdcInsn("|");
        mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/StringBuilder", "append", "(Ljava/lang/String;)Ljava/lang/StringBuilder;", false);
        mv.visitVarInsn(Opcodes.ALOAD, 1);
        mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/StringBuilder", "append", "(Ljava/lang/String;)Ljava/lang/StringBuilder;", false);
        mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/StringBuilder", "toString", "()Ljava/lang/String;", false);
        mv.visitInsn(Opcodes.ARETURN);
        mv.visitMaxs(0, 0);
        mv.visitEnd();

        cw.visitEnd();
        return cw.toByteArray();
    }

    private static final class ForgeModRemapperTestHash {
        static String sha256(Path file) throws Exception {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
            try (InputStream in = Files.newInputStream(file)) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
            }
            return java.util.HexFormat.of().formatHex(md.digest());
        }
    }
}
