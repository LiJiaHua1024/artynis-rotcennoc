package io.github.lijiahua1024.rotcennoc.kernel;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.kernel.cache.CacheStamp;
import io.github.lijiahua1024.rotcennoc.kernel.cache.PlayerCacheProvisioner;
import io.github.lijiahua1024.rotcennoc.kernel.mod.ForgeModDiscoverer;
import io.github.lijiahua1024.rotcennoc.kernel.patch.AccessTransformerApplier;
import io.github.lijiahua1024.rotcennoc.kernel.patch.PatchManifest;
import io.github.lijiahua1024.rotcennoc.kernel.remap.ForgeModRemapper;
import io.github.lijiahua1024.rotcennoc.kernel.remap.SrgToIntermediaryMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Task 25 permanent unit tests closing kernel coverage gaps discovered during sabotage review:
 *   1. ForgeModDiscoverer#extractAndSelectJarInJar highest-version selection & disjoint range error.
 *   2. SrgToIntermediaryMapper#createRemapper owner-qualified bytecode method and field remapping.
 *   3. AccessTransformerApplier#transformAccess -f ACC_FINAL stripping & INVOKESPECIAL -> INVOKEVIRTUAL upgrade.
 *   4. CacheStamp#matches same-size bit-flip and truncation invalidation.
 *   5. PlayerCacheProvisioner#verifyManifest same-size SHA-256 mismatch and ".." path segment rejection.
 *   6. ForgeModRemapper#kernelFingerprint artifact digest suffix and jar-content sensitivity.
 */
class T25KernelFreezeCoverageTest {

    @Test
    void t25BytecodeClassRemapperRemapsOwnerQualifiedMethods(@TempDir Path tempDir) throws Exception {
        SrgToIntermediaryMapper mapper = createT25SyntheticMapper(tempDir);

        ClassWriter cw = new ClassWriter(0);
        cw.visit(
                Opcodes.V17,
                Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER,
                "com/example/t25/T25SrgMethodCaller",
                null,
                "net/minecraft/world/entity/LivingEntity",
                null
        );
        MethodVisitor mv = cw.visitMethod(
                Opcodes.ACC_PROTECTED,
                "m_6475_",
                "(Lnet/minecraft/world/damagesource/DamageSource;F)V",
                null,
                null
        );
        mv.visitCode();
        mv.visitVarInsn(Opcodes.ALOAD, 0);
        mv.visitVarInsn(Opcodes.ALOAD, 1);
        mv.visitVarInsn(Opcodes.FLOAD, 2);
        mv.visitMethodInsn(
                Opcodes.INVOKESPECIAL,
                "net/minecraft/world/entity/LivingEntity",
                "m_6475_",
                "(Lnet/minecraft/world/damagesource/DamageSource;F)V",
                false
        );
        mv.visitInsn(Opcodes.RETURN);
        mv.visitMaxs(3, 3);
        mv.visitEnd();
        cw.visitEnd();

        byte[] srgBytes = cw.toByteArray();
        Path modJar = tempDir.resolve("t25_method_caller.jar");
        try (JarOutputStream jos = new JarOutputStream(Files.newOutputStream(modJar))) {
            jos.putNextEntry(new JarEntry("com/example/t25/T25SrgMethodCaller.class"));
            jos.write(srgBytes);
            jos.closeEntry();
        }
        mapper.loadHierarchy(modJar);

        ClassNode remapped = mapper.remapClassToNode(srgBytes, mapper.createRemapper());
        assertEquals("net/minecraft/class_1309", remapped.superName);
        assertEquals(1, remapped.methods.size());
        MethodNode mn = remapped.methods.get(0);
        assertEquals("method_6074", mn.name, "Overridden SRG method must be remapped via mapMethodName");
        assertEquals("(Lnet/minecraft/class_1282;F)V", mn.desc);

        MethodInsnNode callSite = null;
        for (AbstractInsnNode insn = mn.instructions.getFirst(); insn != null; insn = insn.getNext()) {
            if (insn instanceof MethodInsnNode min) {
                callSite = min;
                break;
            }
        }
        assertNotNull(callSite, "Expected INVOKESPECIAL instruction in remapped method");
        assertEquals("net/minecraft/class_1309", callSite.owner);
        assertEquals("method_6074", callSite.name, "SRG method call must be remapped via mapMethodName");
        assertEquals("(Lnet/minecraft/class_1282;F)V", callSite.desc);
    }

    @Test
    void t25BytecodeClassRemapperRemapsOwnerQualifiedFields(@TempDir Path tempDir) throws Exception {
        SrgToIntermediaryMapper mapper = createT25SyntheticMapper(tempDir);

        ClassWriter cw = new ClassWriter(0);
        cw.visit(
                Opcodes.V17,
                Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER,
                "com/example/t25/T25SrgFieldCaller",
                null,
                "java/lang/Object",
                null
        );
        MethodVisitor mv = cw.visitMethod(
                Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC,
                "readSpeed",
                "(Lnet/minecraft/world/entity/LivingEntity;)F",
                null,
                null
        );
        mv.visitCode();
        mv.visitVarInsn(Opcodes.ALOAD, 0);
        mv.visitFieldInsn(
                Opcodes.GETFIELD,
                "net/minecraft/world/entity/LivingEntity",
                "f_20898_",
                "F"
        );
        mv.visitInsn(Opcodes.FRETURN);
        mv.visitMaxs(1, 1);
        mv.visitEnd();
        cw.visitEnd();

        ClassNode remapped = mapper.remapClassToNode(cw.toByteArray(), mapper.createRemapper());
        assertEquals(1, remapped.methods.size());
        MethodNode mn = remapped.methods.get(0);
        assertEquals("(Lnet/minecraft/class_1309;)F", mn.desc);

        FieldInsnNode fieldSite = null;
        for (AbstractInsnNode insn = mn.instructions.getFirst(); insn != null; insn = insn.getNext()) {
            if (insn instanceof FieldInsnNode fin) {
                fieldSite = fin;
                break;
            }
        }
        assertNotNull(fieldSite, "Expected GETFIELD instruction in remapped method");
        assertEquals("net/minecraft/class_1309", fieldSite.owner);
        assertEquals("field_6253", fieldSite.name, "SRG field access must be remapped via mapFieldName");
        assertEquals("F", fieldSite.desc);
    }

    @Test
    void t25JarInJarVersionRangeSelectsHighestCompatibleAndRejectsDisjoint(@TempDir Path tempDir) throws Exception {
        Path modA = tempDir.resolve("t25_outer_a.jar");
        Path modB = tempDir.resolve("t25_outer_b.jar");
        writeOuterJarWithEmbeddedJij(modA, "t25_outer_a", "com.example.t25", "sharedlib", "1.1.0", "[1.0.0,2.0.0)");
        writeOuterJarWithEmbeddedJij(modB, "t25_outer_b", "com.example.t25", "sharedlib", "1.4.0", "[1.0.0,2.0.0)");

        Method inspectJar = ForgeModDiscoverer.class.getDeclaredMethod("inspectJar", Path.class);
        inspectJar.setAccessible(true);
        Method extractJij = ForgeModDiscoverer.class.getDeclaredMethod(
                "extractAndSelectJarInJar", List.class, Path.class, List.class, Set.class
        );
        extractJij.setAccessible(true);

        Object inspectA = inspectJar.invoke(null, modA);
        Object inspectB = inspectJar.invoke(null, modB);
        List<Object> errors = new ArrayList<>();
        Set<String> seenHashes = new LinkedHashSet<>();

        @SuppressWarnings("unchecked")
        List<Path> selected = (List<Path>) extractJij.invoke(
                null,
                List.of(inspectA, inspectB),
                tempDir.resolve("jij-cache"),
                errors,
                seenHashes
        );

        assertTrue(errors.isEmpty(), "Compatible JiJ ranges must not produce errors: " + errors);
        assertEquals(1, selected.size(), "Expected exactly 1 selected JiJ jar");
        try (ZipFile zf = new ZipFile(selected.get(0).toFile())) {
            ZipEntry marker = zf.getEntry("META-INF/t25-version.txt");
            assertNotNull(marker, "Selected JiJ jar missing marker");
            try (InputStream is = zf.getInputStream(marker)) {
                String selectedVer = new String(is.readAllBytes(), StandardCharsets.UTF_8);
                assertEquals("1.4.0", selectedVer, "Expected highest compatible JiJ version 1.4.0 over first-seen 1.1.0");
            }
        }

        // Disjoint version ranges must record an EarlyLoadingException.ExceptionData error
        Path disjA = tempDir.resolve("t25_disj_a.jar");
        Path disjB = tempDir.resolve("t25_disj_b.jar");
        writeOuterJarWithEmbeddedJij(disjA, "t25_disj_a", "com.example.t25", "disjointlib", "1.1.0", "[1.0.0,1.2.0)");
        writeOuterJarWithEmbeddedJij(disjB, "t25_disj_b", "com.example.t25", "disjointlib", "1.6.0", "[1.5.0,2.0.0)");
        List<Object> disjErrors = new ArrayList<>();
        @SuppressWarnings("unchecked")
        List<Path> disjSelected = (List<Path>) extractJij.invoke(
                null,
                List.of(inspectJar.invoke(null, disjA), inspectJar.invoke(null, disjB)),
                tempDir.resolve("jij-disj-cache"),
                disjErrors,
                new LinkedHashSet<String>()
        );
        assertTrue(disjSelected.isEmpty(), "Disjoint JiJ ranges must not select any jar");
        assertEquals(1, disjErrors.size(), "Disjoint JiJ ranges must report 1 brokenfile error");
    }

    @Test
    void t25AccessTransformerStripsFinalAndUpgradesInvokeSpecial() {
        ClassNode cn = new ClassNode();
        cn.version = Opcodes.V17;
        cn.access = Opcodes.ACC_PUBLIC | Opcodes.ACC_FINAL | Opcodes.ACC_SUPER;
        cn.name = "net/minecraft/class_992501";
        cn.superName = "java/lang/Object";

        FieldNode fn = new FieldNode(
                Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC | Opcodes.ACC_FINAL,
                "field_2501",
                "I",
                null,
                null
        );
        cn.fields.add(fn);

        MethodNode privMn = new MethodNode(
                Opcodes.ACC_PRIVATE | Opcodes.ACC_FINAL,
                "method_2501",
                "()I",
                null,
                null
        );
        privMn.instructions.add(new InsnNode(Opcodes.ICONST_1));
        privMn.instructions.add(new InsnNode(Opcodes.IRETURN));
        cn.methods.add(privMn);

        MethodNode callerMn = new MethodNode(Opcodes.ACC_PUBLIC, "caller_2501", "()I", null, null);
        callerMn.instructions.add(new VarInsnNode(Opcodes.ALOAD, 0));
        callerMn.instructions.add(new MethodInsnNode(
                Opcodes.INVOKESPECIAL, cn.name, "method_2501", "()I", false
        ));
        callerMn.instructions.add(new InsnNode(Opcodes.IRETURN));
        cn.methods.add(callerMn);

        List<PatchManifest.AccessTransformerEntry> entries = List.of(
                new PatchManifest.AccessTransformerEntry(
                        "public-f net.minecraft.class_992501", "public-f", cn.name, cn.name, "class", null, null, null, "apply"
                ),
                new PatchManifest.AccessTransformerEntry(
                        "public-f net.minecraft.class_992501 f_2501_", "public-f", cn.name, cn.name, "field", "f_2501_", "field_2501", null, "apply"
                ),
                new PatchManifest.AccessTransformerEntry(
                        "protected-f net.minecraft.class_992501 m_2501_()I", "protected-f", cn.name, cn.name, "method", "m_2501_", "method_2501", "()I", "apply"
                )
        );

        boolean changed = AccessTransformerApplier.apply(cn, entries);
        assertTrue(changed, "AT application should report changed=true");
        assertEquals(0, cn.access & Opcodes.ACC_FINAL, "public-f on class must clear ACC_FINAL");
        assertEquals(0, fn.access & Opcodes.ACC_FINAL, "public-f on field must clear ACC_FINAL");
        assertNotEquals(0, fn.access & Opcodes.ACC_PUBLIC, "public-f on field must set ACC_PUBLIC");
        assertEquals(0, privMn.access & Opcodes.ACC_FINAL, "protected-f on method must clear ACC_FINAL");
        assertEquals(0, privMn.access & Opcodes.ACC_PRIVATE, "protected-f on method must clear ACC_PRIVATE");
        assertNotEquals(0, privMn.access & Opcodes.ACC_PROTECTED, "protected-f on method must set ACC_PROTECTED");

        MethodInsnNode callSite = null;
        for (AbstractInsnNode insn = callerMn.instructions.getFirst(); insn != null; insn = insn.getNext()) {
            if (insn instanceof MethodInsnNode min && "method_2501".equals(min.name)) {
                callSite = min;
                break;
            }
        }
        assertNotNull(callSite, "Self-call instruction missing");
        assertEquals(
                Opcodes.INVOKEVIRTUAL,
                callSite.getOpcode(),
                "Widening private instance method must upgrade same-class INVOKESPECIAL to INVOKEVIRTUAL"
        );
    }

    @Test
    void t25CacheStampDetectsSameSizeBitFlipAndTruncation(@TempDir Path tempDir) throws Exception {
        Path outJar = tempDir.resolve("t25-cached-output.jar");
        byte[] original = "artynis-t25-cache-payload-0123456789".getBytes(StandardCharsets.UTF_8);
        Files.write(outJar, original);

        Path stamp = tempDir.resolve("t25-cached-output.stamp");
        Files.writeString(stamp, CacheStamp.stampFor("t25-v1", outJar), StandardCharsets.UTF_8);
        assertTrue(CacheStamp.matches(stamp, "t25-v1", outJar), "Fresh CacheStamp must match");

        // Flip 1 byte while keeping exact same byte length
        byte[] flipped = original.clone();
        flipped[10] ^= 0x01;
        Files.write(outJar, flipped);
        assertEquals(original.length, Files.size(outJar));
        assertFalse(CacheStamp.matches(stamp, "t25-v1", outJar), "Same-size bit-flip must invalidate CacheStamp");

        // Restore then truncate 1 byte
        Files.write(outJar, original);
        assertTrue(CacheStamp.matches(stamp, "t25-v1", outJar));
        byte[] truncated = new byte[original.length - 1];
        System.arraycopy(original, 0, truncated, 0, truncated.length);
        Files.write(outJar, truncated);
        assertFalse(CacheStamp.matches(stamp, "t25-v1", outJar), "Truncated output jar must invalidate CacheStamp");
    }

    @Test
    void t25PlayerCacheVerifyManifestDetectsBitFlipAndDotDotSegments(@TempDir Path tempDir) throws Exception {
        Path cacheDir = tempDir.resolve("player-cache").toAbsolutePath().normalize();
        Files.createDirectories(cacheDir);

        Method reqMethod = PlayerCacheProvisioner.class.getDeclaredMethod("requiredInputs");
        reqMethod.setAccessible(true);
        @SuppressWarnings("unchecked")
        List<String> requiredRelPaths = (List<String>) reqMethod.invoke(null);
        assertFalse(requiredRelPaths.isEmpty());

        JsonArray filesArr = new JsonArray();
        for (int i = 0; i < requiredRelPaths.size(); i++) {
            String rel = requiredRelPaths.get(i);
            Path p = cacheDir.resolve(rel);
            Files.createDirectories(p.getParent());
            byte[] payload = ("t25-managed-file-" + i + "-" + rel).getBytes(StandardCharsets.UTF_8);
            if (rel.endsWith(".jar") || rel.endsWith(".zip")) {
                java.io.ByteArrayOutputStream archive = new java.io.ByteArrayOutputStream();
                try (java.util.zip.ZipOutputStream zip = new java.util.zip.ZipOutputStream(archive)) {
                    zip.putNextEntry(new java.util.zip.ZipEntry("entry.txt"));
                    zip.write(payload);
                    zip.closeEntry();
                }
                payload = archive.toByteArray();
            }
            Files.write(p, payload);

            JsonObject entry = new JsonObject();
            entry.addProperty("path", rel);
            entry.addProperty("size", payload.length);
            entry.addProperty("sha256", sha256Hex(payload));
            filesArr.add(entry);
        }

        Path manifestPath = cacheDir.resolve("artynis-cache-manifest.json");
        writeManifestJson(manifestPath, filesArr);

        Method verifyMethod = PlayerCacheProvisioner.class.getDeclaredMethod("verifyManifest", Path.class, Path.class);
        verifyMethod.setAccessible(true);

        Object okRes = verifyMethod.invoke(null, cacheDir, manifestPath);
        assertTrue(readRecordBoolean(okRes, "valid"), "Valid manifest must pass verifyManifest: " + readRecordString(okRes, "reason"));

        // 1. Same-size 1-bit flip in first managed file must fail SHA-256 verification
        String targetRel = requiredRelPaths.get(0);
        Path targetFile = cacheDir.resolve(targetRel);
        byte[] origBytes = Files.readAllBytes(targetFile);
        byte[] badBytes = origBytes.clone();
        badBytes[0] ^= 0x01;
        Files.write(targetFile, badBytes);

        Object hashFailRes = verifyMethod.invoke(null, cacheDir, manifestPath);
        assertFalse(readRecordBoolean(hashFailRes, "valid"), "Same-size bit-flip must fail verifyManifest");
        assertTrue(
                readRecordString(hashFailRes, "reason").contains("sha256 mismatch"),
                "Expected sha256 mismatch reason, got: " + readRecordString(hashFailRes, "reason")
        );

        // Restore valid file bytes
        Files.write(targetFile, origBytes);
        assertTrue(readRecordBoolean(verifyMethod.invoke(null, cacheDir, manifestPath), "valid"));

        // 2. Unnormalized ".." segment that still resolves inside cacheDir must be rejected
        int slash = targetRel.indexOf('/');
        assertTrue(slash > 0, "Expected subdirectory in required path: " + targetRel);
        String firstSeg = targetRel.substring(0, slash);
        String dotDotRel = firstSeg + "/../" + targetRel;
        filesArr.get(0).getAsJsonObject().addProperty("path", dotDotRel);
        writeManifestJson(manifestPath, filesArr);

        Object dotDotRes = verifyMethod.invoke(null, cacheDir, manifestPath);
        assertFalse(readRecordBoolean(dotDotRes, "valid"), "Manifest path containing '..' must be rejected");
        assertTrue(
                readRecordString(dotDotRes, "reason").contains("unsafe manifest path"),
                "Expected unsafe manifest path reason, got: " + readRecordString(dotDotRes, "reason")
        );
    }

    @Test
    void t25KernelFingerprintIncludesArtifactDigestAndChangesWithJarContent(@TempDir Path tempDir) throws Exception {
        Field cacheField = ForgeModRemapper.class.getDeclaredField("cachedKernelFingerprint");
        cacheField.setAccessible(true);
        cacheField.set(null, null);

        String activeFp = ForgeModRemapper.kernelFingerprint();
        assertNotNull(activeFp);
        assertTrue(
                activeFp.startsWith(ForgeModRemapper.MOD_REMAP_SCHEMA_VERSION + "|")
                        && activeFp.length() > ForgeModRemapper.MOD_REMAP_SCHEMA_VERSION.length() + 1,
                "kernelFingerprint() must append artifact digest/timestamp suffix beyond bare schema version, got: " + activeFp
        );

        // Also test JAR-backed CodeSource hashing across two distinct jars in isolated child-first loaders
        Path jarA = tempDir.resolve("t25-kernel-a.jar");
        Path jarB = tempDir.resolve("t25-kernel-b.jar");
        writeMinimalRemapperJar(jarA, "variant-A");
        writeMinimalRemapperJar(jarB, "variant-B-modified");

        String fpA = invokeKernelFingerprintInIsolatedJar(jarA);
        String fpB = invokeKernelFingerprintInIsolatedJar(jarB);
        assertTrue(fpA.matches(java.util.regex.Pattern.quote(ForgeModRemapper.MOD_REMAP_SCHEMA_VERSION + "|") + "[0-9a-f]{16}"), "Unexpected jar fpA: " + fpA);
        assertTrue(fpB.matches(java.util.regex.Pattern.quote(ForgeModRemapper.MOD_REMAP_SCHEMA_VERSION + "|") + "[0-9a-f]{16}"), "Unexpected jar fpB: " + fpB);
        assertNotEquals(fpA, fpB, "Modifying kernel jar content must change kernelFingerprint()");
    }

    private static SrgToIntermediaryMapper createT25SyntheticMapper(Path tempDir) throws IOException {
        Path mojMap = tempDir.resolve("t25_mojang.txt");
        Files.writeString(
                mojMap,
                "net.minecraft.world.entity.LivingEntity -> aab:\n"
                        + "net.minecraft.world.damagesource.DamageSource -> aac:\n",
                StandardCharsets.UTF_8
        );

        Path mcpZip = tempDir.resolve("t25_mcp.zip");
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(mcpZip))) {
            zos.putNextEntry(new ZipEntry("config/joined.tsrg"));
            String tsrg = "tsrg2 left right id\n"
                    + "aab aab\n"
                    + "\ta f_20898_ 0\n"
                    + "\tb (Laac;F)V m_6475_ 0\n";
            zos.write(tsrg.getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
        }

        Path interJar = tempDir.resolve("t25_intermediary.jar");
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(interJar))) {
            zos.putNextEntry(new ZipEntry("mappings/mappings.tiny"));
            String tiny = "tiny\t2\t0\tofficial\tintermediary\n"
                    + "c\taab\tnet/minecraft/class_1309\n"
                    + "\tf\tF\ta\tfield_6253\n"
                    + "\tm\t(Laac;F)V\tb\tmethod_6074\n"
                    + "c\taac\tnet/minecraft/class_1282\n";
            zos.write(tiny.getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
        }

        SrgToIntermediaryMapper mapper = new SrgToIntermediaryMapper();
        mapper.load(mojMap, mcpZip, interJar);
        return mapper;
    }

    private static String invokeKernelFingerprintInIsolatedJar(Path jarPath) throws Exception {
        ClassLoader parent = ForgeModRemapper.class.getClassLoader();
        try (URLClassLoader childFirst = new URLClassLoader(new URL[]{jarPath.toUri().toURL()}, parent) {
            @Override
            protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
                if ("io.github.lijiahua1024.rotcennoc.kernel.remap.ForgeModRemapper".equals(name)
                        || name.startsWith("io.github.lijiahua1024.rotcennoc.kernel.cache.CacheStamp")) {
                    synchronized (getClassLoadingLock(name)) {
                        Class<?> c = findLoadedClass(name);
                        if (c == null) {
                            c = findClass(name);
                        }
                        if (resolve) {
                            resolveClass(c);
                        }
                        return c;
                    }
                }
                return super.loadClass(name, resolve);
            }
        }) {
            Class<?> cls = Class.forName(
                    "io.github.lijiahua1024.rotcennoc.kernel.remap.ForgeModRemapper",
                    true,
                    childFirst
            );
            return (String) cls.getMethod("kernelFingerprint").invoke(null);
        }
    }

    private static void writeMinimalRemapperJar(Path dstJar, String marker) throws IOException {
        ClassLoader cl = ForgeModRemapper.class.getClassLoader();
        String[] classes = {
                "io/github/lijiahua1024/rotcennoc/kernel/remap/ForgeModRemapper.class",
                "io/github/lijiahua1024/rotcennoc/kernel/mod/ForgeModDiscoverer.class",
                "io/github/lijiahua1024/rotcennoc/kernel/cache/CacheStamp.class",
        };
        try (JarOutputStream jos = new JarOutputStream(Files.newOutputStream(dstJar))) {
            for (String entryName : classes) {
                try (InputStream is = cl.getResourceAsStream(entryName)) {
                    assertNotNull(is, "Missing class resource: " + entryName);
                    jos.putNextEntry(new JarEntry(entryName));
                    jos.write(is.readAllBytes());
                    jos.closeEntry();
                }
            }
            jos.putNextEntry(new JarEntry("META-INF/t25-marker.txt"));
            jos.write(marker.getBytes(StandardCharsets.UTF_8));
            jos.closeEntry();
        }
    }

    private static void writeManifestJson(Path manifestPath, JsonArray filesArr) throws IOException {
        JsonObject root = new JsonObject();
        root.addProperty("schema", 1);
        root.addProperty("mc_version", "1.20.1");
        root.addProperty("forge_version", "47.4.32");
        root.add("files", filesArr);
        Files.writeString(
                manifestPath,
                new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create().toJson(root),
                StandardCharsets.UTF_8
        );
    }

    private static boolean readRecordBoolean(Object rec, String accessor) throws Exception {
        Method m = rec.getClass().getDeclaredMethod(accessor);
        m.setAccessible(true);
        return (Boolean) m.invoke(rec);
    }

    private static String readRecordString(Object rec, String accessor) throws Exception {
        Method m = rec.getClass().getDeclaredMethod(accessor);
        m.setAccessible(true);
        return (String) m.invoke(rec);
    }

    private static String sha256Hex(byte[] data) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        byte[] dig = md.digest(data);
        StringBuilder sb = new StringBuilder(dig.length * 2);
        for (byte b : dig) {
            sb.append(Character.forDigit((b >> 4) & 0xF, 16));
            sb.append(Character.forDigit(b & 0xF, 16));
        }
        return sb.toString();
    }

    private static void writeOuterJarWithEmbeddedJij(
            Path outerJar,
            String outerModId,
            String group,
            String artifact,
            String artifactVersion,
            String rangeSpec
    ) throws IOException {
        ByteArrayOutputStream innerBuf = new ByteArrayOutputStream();
        try (JarOutputStream innerJos = new JarOutputStream(innerBuf)) {
            innerJos.putNextEntry(new JarEntry("META-INF/t25-version.txt"));
            innerJos.write(artifactVersion.getBytes(StandardCharsets.UTF_8));
            innerJos.closeEntry();
        }
        byte[] innerBytes = innerBuf.toByteArray();

        String modsToml = "modLoader=\"javafml\"\nloaderVersion=\"[47,)\"\nlicense=\"LGPL-2.1-only\"\n"
                + "[[mods]]\nmodId=\"" + outerModId + "\"\nversion=\"1.0.0\"\n";

        JsonObject idObj = new JsonObject();
        idObj.addProperty("group", group);
        idObj.addProperty("artifact", artifact);
        JsonObject verObj = new JsonObject();
        verObj.addProperty("range", rangeSpec);
        verObj.addProperty("artifactVersion", artifactVersion);
        JsonObject jarEntry = new JsonObject();
        jarEntry.add("identifier", idObj);
        jarEntry.add("version", verObj);
        jarEntry.addProperty("path", "META-INF/jarjar/" + artifact + "-" + artifactVersion + ".jar");
        jarEntry.addProperty("isObfuscated", false);
        JsonArray jarsArr = new JsonArray();
        jarsArr.add(jarEntry);
        JsonObject metaRoot = new JsonObject();
        metaRoot.add("jars", jarsArr);

        try (JarOutputStream jos = new JarOutputStream(Files.newOutputStream(outerJar))) {
            jos.putNextEntry(new JarEntry("META-INF/mods.toml"));
            jos.write(modsToml.getBytes(StandardCharsets.UTF_8));
            jos.closeEntry();

            jos.putNextEntry(new JarEntry("META-INF/jarjar/metadata.json"));
            jos.write(metaRoot.toString().getBytes(StandardCharsets.UTF_8));
            jos.closeEntry();

            jos.putNextEntry(new JarEntry("META-INF/jarjar/" + artifact + "-" + artifactVersion + ".jar"));
            jos.write(innerBytes);
            jos.closeEntry();
        }
    }
}
