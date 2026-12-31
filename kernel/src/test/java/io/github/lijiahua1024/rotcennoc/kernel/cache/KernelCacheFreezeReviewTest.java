package io.github.lijiahua1024.rotcennoc.kernel.cache;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.lijiahua1024.rotcennoc.kernel.ArtynisPatchInstaller;
import io.github.lijiahua1024.rotcennoc.kernel.adapt.AdaptModels;
import io.github.lijiahua1024.rotcennoc.kernel.adapt.MixinAutoAdapter;
import io.github.lijiahua1024.rotcennoc.kernel.bridge.ArtynisCollisionDispatch;
import io.github.lijiahua1024.rotcennoc.kernel.mod.ForgeModDiscoverer;
import io.github.lijiahua1024.rotcennoc.kernel.patch.AccessTransformerParser;
import io.github.lijiahua1024.rotcennoc.kernel.patch.FmlBytecodeTransforms;
import io.github.lijiahua1024.rotcennoc.kernel.patch.PatchManifest;
import io.github.lijiahua1024.rotcennoc.kernel.patch.SafeClassWriter;
import io.github.lijiahua1024.rotcennoc.kernel.remap.ForgeApiRemapper;
import io.github.lijiahua1024.rotcennoc.kernel.remap.ForgeModRemapper;
import io.github.lijiahua1024.rotcennoc.kernel.remap.SrgToIntermediaryMapper;
import io.github.lijiahua1024.rotcennoc.kernel.remap.SyntheticLambdaResolver;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.loading.JarVersionLookupHandler;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Handle;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.commons.Remapper;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.InvokeDynamicInsnNode;
import org.objectweb.asm.tree.LocalVariableNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.CodeSource;
import java.security.ProtectionDomain;
import java.security.cert.Certificate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Task 26 freeze review tests for the {@code cache} direction:
 * C1..C5 reproduce confirmed caching defects in {@code kernel/};
 * {@link #testT26CacheCleanPathsActiveAudit} actively verifies non-defective cache paths.
 */
class KernelCacheFreezeReviewTest {

    private static SrgToIntermediaryMapper createSyntheticMapper(Path tempDir) throws IOException {
        Path mojMap = tempDir.resolve("mojang-t26-cache.txt");
        Files.writeString(mojMap, """
                net.minecraft.world.entity.LivingEntity -> aab:
                net.minecraft.world.damagesource.DamageSource -> aac:
                net.minecraft.world.item.ItemStack -> aad:
                net.minecraft.world.level.block.Block -> aae:
                net.minecraft.world.level.block.Block$AddedOne -> aaf:
                net.minecraft.world.level.block.Block$AddedTwo -> aag:
                net.minecraft.client.server.LanServerPinger -> aah:
                """, StandardCharsets.UTF_8);

        Path mcpZip = tempDir.resolve("mcp-t26-cache.zip");
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(mcpZip))) {
            zos.putNextEntry(new ZipEntry("config/joined.tsrg"));
            zos.write("""
                    tsrg2 left right id
                    aab aab
                    \ta f_20898_ 0
                    \tb (Laac;F)V m_6475_ 0
                    \tc (Laac;F)Z m_6469_ 0
                    aad aad
                    \tx f_41589_ 0
                    aae aae
                    aaf aaf
                    aag aag
                    aah aah
                    """.getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
        }

        Path interJar = tempDir.resolve("intermediary-t26-cache.jar");
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(interJar))) {
            zos.putNextEntry(new ZipEntry("mappings/mappings.tiny"));
            zos.write("""
                    tiny\t2\t0\tofficial\tintermediary
                    c\taab\tnet/minecraft/class_1309
                    \tf\tF\ta\tfield_6253
                    \tm\t(Laac;F)V\tb\tmethod_6074
                    \tm\t(Laac;F)Z\tc\tmethod_5643
                    c\taac\tnet/minecraft/class_1282
                    c\taad\tnet/minecraft/class_1799
                    \tf\tI\tx\tfield_8031
                    c\taae\tnet/minecraft/class_2248
                    c\taaf\tnet/minecraft/class_2248$AddedOne
                    c\taag\tnet/minecraft/class_2248$AddedTwo
                    c\taah\tnet/minecraft/class_1133
                    """.getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
        }

        SrgToIntermediaryMapper mapper = new SrgToIntermediaryMapper();
        mapper.load(mojMap, mcpZip, interJar);
        return mapper;
    }

    private static byte[] buildMinimalClass(String internalName, String superInternal) {
        ClassWriter cw = new ClassWriter(0);
        cw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, internalName, null, superInternal, null);
        MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        mv.visitCode();
        mv.visitVarInsn(Opcodes.ALOAD, 0);
        mv.visitMethodInsn(Opcodes.INVOKESPECIAL, superInternal, "<init>", "()V", false);
        mv.visitInsn(Opcodes.RETURN);
        mv.visitMaxs(1, 1);
        mv.visitEnd();
        cw.visitEnd();
        return cw.toByteArray();
    }

    private static void writeSingleClassZip(Path dst, String entryName, byte[] content) throws IOException {
        Files.createDirectories(dst.getParent());
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(dst))) {
            ZipEntry ze = new ZipEntry(entryName);
            zos.putNextEntry(ze);
            zos.write(content);
            zos.closeEntry();
        }
    }

    /**
     * Defect C1:
     * 1) Corrupted {@code .artynis-cache-manifest.json} (non-UTF-8 binary garbage, wrong JSON primitive
     *    types, or missing fields inside {@code files[]}) throws uncaught exceptions from
     *    {@code verifyManifest} instead of returning {@code valid=false} to trigger regeneration.
     * 2) When {@code .artynis-cache-manifest.json} is absent, {@code missingRequiredInputs} checks only
     *    {@code Files.size(p) == 0}, accepting a 64-byte truncated/corrupted required jar as complete.
     * 3) {@code cleanManaged} leaves stale derived {@code remapped/} jars behind when wiping an
     *    invalidated cache directory.
     */
    @Test
    @SuppressWarnings("unchecked")
    void testT26CacheC1PlayerProvisionerCorruptedManifestAndStaleRemapped(@TempDir Path tempDir) throws Exception {
        Method verifyManifest = PlayerCacheProvisioner.class.getDeclaredMethod("verifyManifest", Path.class, Path.class);
        verifyManifest.setAccessible(true);
        Method validAccessor = verifyManifest.getReturnType().getDeclaredMethod("valid");
        validAccessor.setAccessible(true);

        Path cacheDir = tempDir.resolve("player-cache");
        Files.createDirectories(cacheDir);
        Path manifestPath = cacheDir.resolve(".artynis-cache-manifest.json");

        // 1a. Non-UTF-8 binary corruption in manifest must return valid=false (not throw MalformedInputException)
        Files.write(manifestPath, new byte[]{(byte) 0xFF, (byte) 0xFE, (byte) 0x80, 0x00});
        Object vBinary = invokeUnwrapped(verifyManifest, cacheDir, manifestPath);
        assertFalse((Boolean) validAccessor.invoke(vBinary), "Binary-corrupted manifest must report invalid");

        // 1b. Wrong JSON type on schema field must return valid=false (not throw NumberFormatException)
        Files.writeString(manifestPath, "{\"schema\":\"corrupt\"}", StandardCharsets.UTF_8);
        Object vBadSchema = invokeUnwrapped(verifyManifest, cacheDir, manifestPath);
        assertFalse((Boolean) validAccessor.invoke(vBadSchema), "Non-integer schema manifest must report invalid");

        // 1c. Missing entry fields inside files[] must return valid=false (not throw NullPointerException)
        Files.writeString(
                manifestPath,
                "{\"schema\":1,\"mc_version\":\"1.20.1\",\"forge_version\":\"47.4.32\",\"files\":[{}]}",
                StandardCharsets.UTF_8
        );
        Object vMissingFields = invokeUnwrapped(verifyManifest, cacheDir, manifestPath);
        assertFalse((Boolean) validAccessor.invoke(vMissingFields), "Manifest with incomplete file object must report invalid");

        // 2. When manifest is absent, a 64-byte truncated required jar must NOT pass missingRequiredInputs
        Files.deleteIfExists(manifestPath);
        Method requiredInputsM = PlayerCacheProvisioner.class.getDeclaredMethod("requiredInputs");
        requiredInputsM.setAccessible(true);
        Method missingRequiredM = PlayerCacheProvisioner.class.getDeclaredMethod("missingRequiredInputs", Path.class);
        missingRequiredM.setAccessible(true);

        List<String> reqs = (List<String>) requiredInputsM.invoke(null);
        byte[] validClass = buildMinimalClass("com/example/Dummy", "java/lang/Object");
        for (String rel : reqs) {
            Path p = cacheDir.resolve(rel);
            if (rel.endsWith(".jar") || rel.endsWith(".zip")) {
                writeSingleClassZip(p, "com/example/Dummy.class", validClass);
            } else {
                Files.createDirectories(p.getParent());
                Files.writeString(p, "# mappings\n", StandardCharsets.UTF_8);
            }
        }
        Path truncatedUniversal = cacheDir.resolve("downloads/forge-1.20.1-47.4.32-universal.jar");
        Files.write(truncatedUniversal, "truncated-64-byte-partial-jar-not-a-valid-zip-archive-0123456789".getBytes(StandardCharsets.UTF_8));
        List<String> missingAfterTruncate = (List<String>) invokeUnwrapped(missingRequiredM, cacheDir);
        assertFalse(
                missingAfterTruncate.isEmpty(),
                "Truncated 64-byte non-zip required jar must be rejected when manifest is absent"
        );

        // 3. cleanManaged must remove stale derived remapped/ jars alongside upstream cache directories
        Path staleRemapped = cacheDir.resolve("remapped/stale-derived.jar");
        Files.createDirectories(staleRemapped.getParent());
        Files.writeString(staleRemapped, "stale", StandardCharsets.UTF_8);
        Method cleanManagedM = PlayerCacheProvisioner.class.getDeclaredMethod("cleanManaged", Path.class);
        cleanManagedM.setAccessible(true);
        invokeUnwrapped(cleanManagedM, cacheDir);
        assertFalse(Files.exists(staleRemapped), "cleanManaged must wipe stale derived remapped/ cache");
    }

    /**
     * Defect C2:
     * {@code ForgeModRemapper.remapJar} serves a stale cached remapped mod jar on disk when:
     * 1) Post-patch target class bytecode changes between Forge-replaced ({@code artynis$forge$lambda$...})
     *    and vanilla-reverted ({@code method_xxxxx}, e.g. after D24 fallback, D30 {@code keep_vanilla},
     *    or {@code conflicts.json} update), leaving the cached mod refmap pointing at a non-existent
     *    synthetic lambda method; or
     * 2) {@code modClassAts} changes for the same mod jar without changing its SHA-256.
     */
    @Test
    void testT26CacheC2ForgeModRemapperInvalidatesOnPostPatchLambdaAndAtChanges(@TempDir Path tempDir) throws Exception {
        SrgToIntermediaryMapper mapper = createSyntheticMapper(tempDir);
        Remapper remapper = mapper.createRemapper();

        // Build Forge SRG ClassNode for LivingEntity with hurt -> lambda$hurt$25(ItemStack)V
        Handle lmf = new Handle(
                Opcodes.H_INVOKESTATIC,
                "java/lang/invoke/LambdaMetafactory",
                "metafactory",
                "(Ljava/lang/invoke/MethodHandles$Lookup;Ljava/lang/String;Ljava/lang/invoke/MethodType;"
                        + "Ljava/lang/invoke/MethodType;Ljava/lang/invoke/MethodHandle;Ljava/lang/invoke/MethodType;)"
                        + "Ljava/lang/invoke/CallSite;",
                false
        );
        ClassNode forgeSrgLiving = new ClassNode();
        forgeSrgLiving.version = Opcodes.V17;
        forgeSrgLiving.name = "net/minecraft/world/entity/LivingEntity";
        forgeSrgLiving.superName = "java/lang/Object";
        MethodNode srgHurt = new MethodNode(Opcodes.ACC_PUBLIC, "m_6469_", "(Lnet/minecraft/world/damagesource/DamageSource;F)Z", null, null);
        srgHurt.instructions.add(new InvokeDynamicInsnNode(
                "accept",
                "(Lnet/minecraft/world/entity/LivingEntity;)Ljava/util/function/Consumer;",
                lmf,
                Type.getMethodType("(Ljava/lang/Object;)V"),
                new Handle(Opcodes.H_INVOKESPECIAL, "net/minecraft/world/entity/LivingEntity",
                        "lambda$hurt$25", "(Lnet/minecraft/world/item/ItemStack;)V", false),
                Type.getMethodType("(Lnet/minecraft/world/item/ItemStack;)V")
        ));
        srgHurt.instructions.add(new InsnNode(Opcodes.ICONST_1));
        srgHurt.instructions.add(new InsnNode(Opcodes.IRETURN));
        forgeSrgLiving.methods.add(srgHurt);
        forgeSrgLiving.methods.add(new MethodNode(
                Opcodes.ACC_PRIVATE | Opcodes.ACC_SYNTHETIC,
                "lambda$hurt$25", "(Lnet/minecraft/world/item/ItemStack;)V", null, null
        ));

        // Target Intermediary state 1: hurt is Forge-replaced -> contains artynis$forge$lambda$hurt$25
        ClassNode targetReplaced = new ClassNode();
        targetReplaced.version = Opcodes.V17;
        targetReplaced.name = "net/minecraft/class_1309";
        targetReplaced.superName = "java/lang/Object";
        targetReplaced.methods.add(new MethodNode(
                Opcodes.ACC_PRIVATE | Opcodes.ACC_SYNTHETIC,
                "artynis$forge$lambda$hurt$25", "(Lnet/minecraft/class_1799;)V", null, null
        ));

        // Target Intermediary state 2: hurt reverted to vanilla -> only vanilla method_99901 exists
        ClassNode targetReverted = new ClassNode();
        targetReverted.version = Opcodes.V17;
        targetReverted.name = "net/minecraft/class_1309";
        targetReverted.superName = "java/lang/Object";
        MethodNode interHurt = new MethodNode(Opcodes.ACC_PUBLIC, "method_5643", "(Lnet/minecraft/class_1282;F)Z", null, null);
        interHurt.instructions.add(new InvokeDynamicInsnNode(
                "accept",
                "(Lnet/minecraft/class_1309;)Ljava/util/function/Consumer;",
                lmf,
                Type.getMethodType("(Ljava/lang/Object;)V"),
                new Handle(Opcodes.H_INVOKESPECIAL, "net/minecraft/class_1309",
                        "method_99901", "(Lnet/minecraft/class_1799;)V", false),
                Type.getMethodType("(Lnet/minecraft/class_1799;)V")
        ));
        interHurt.instructions.add(new InsnNode(Opcodes.ICONST_1));
        interHurt.instructions.add(new InsnNode(Opcodes.IRETURN));
        targetReverted.methods.add(interHurt);
        targetReverted.methods.add(new MethodNode(
                Opcodes.ACC_PRIVATE | Opcodes.ACC_SYNTHETIC,
                "method_99901", "(Lnet/minecraft/class_1799;)V", null, null
        ));

        // Build synthetic Forge mod jar with a Mixin + refmap targeting lambda$hurt$25 and a private field
        ClassWriter helperCw = new ClassWriter(0);
        helperCw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, "com/example/t26cache/ModHelper", null, "java/lang/Object", null);
        helperCw.visitField(Opcodes.ACC_PRIVATE, "secretValue", "I", null, null).visitEnd();
        helperCw.visitEnd();

        ClassWriter mixinCw = new ClassWriter(0);
        mixinCw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC | Opcodes.ACC_ABSTRACT, "com/example/t26cache/HurtLambdaMixin", null, "java/lang/Object", null);
        AnnotationVisitor ma = mixinCw.visitAnnotation("Lorg/spongepowered/asm/mixin/Mixin;", false);
        AnnotationVisitor av = ma.visitArray("value");
        av.visit(null, Type.getType("Lnet/minecraft/world/entity/LivingEntity;"));
        av.visitEnd();
        ma.visitEnd();
        MethodVisitor mv = mixinCw.visitMethod(Opcodes.ACC_PRIVATE, "onLambda", "(Lnet/minecraft/world/item/ItemStack;)V", null, null);
        AnnotationVisitor inj = mv.visitAnnotation("Lorg/spongepowered/asm/mixin/injection/Inject;", true);
        AnnotationVisitor mArr = inj.visitArray("method");
        mArr.visit(null, "lambda$hurt$25");
        mArr.visitEnd();
        inj.visitEnd();
        mv.visitCode();
        mv.visitInsn(Opcodes.RETURN);
        mv.visitMaxs(0, 2);
        mv.visitEnd();
        mixinCw.visitEnd();

        String mixinCfg = """
                {
                  "required": true,
                  "package": "com.example.t26cache",
                  "refmap": "t26cache.refmap.json",
                  "mixins": ["HurtLambdaMixin"]
                }
                """;
        String refmapJson = """
                {
                  "mappings": {
                    "com/example/t26cache/HurtLambdaMixin": {
                      "lambda$hurt$25": "Lnet/minecraft/world/entity/LivingEntity;lambda$hurt$25(Lnet/minecraft/world/item/ItemStack;)V"
                    }
                  },
                  "data": {
                    "searge": {
                      "com/example/t26cache/HurtLambdaMixin": {
                        "lambda$hurt$25": "Lnet/minecraft/world/entity/LivingEntity;lambda$hurt$25(Lnet/minecraft/world/item/ItemStack;)V"
                      }
                    }
                  }
                }
                """;

        Path modJar = tempDir.resolve("t26-cache-mod.jar");
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(modJar))) {
            zos.putNextEntry(new ZipEntry("com/example/t26cache/ModHelper.class"));
            zos.write(helperCw.toByteArray());
            zos.closeEntry();
            zos.putNextEntry(new ZipEntry("com/example/t26cache/HurtLambdaMixin.class"));
            zos.write(mixinCw.toByteArray());
            zos.closeEntry();
            zos.putNextEntry(new ZipEntry("t26cache.mixins.json"));
            zos.write(mixinCfg.getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
            zos.putNextEntry(new ZipEntry("t26cache.refmap.json"));
            zos.write(refmapJson.getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
        }
        String srcSha = ForgeModDiscoverer.sha256File(modJar);

        String prevRemapped = System.getProperty("artynis.remapped.dir");
        System.setProperty("artynis.remapped.dir", tempDir.resolve("remapped").toString());
        try {
            SyntheticLambdaResolver resolverReplaced = new SyntheticLambdaResolver(
                    mapper, remapper,
                    moj -> "net/minecraft/world/entity/LivingEntity".equals(moj) ? forgeSrgLiving : null,
                    inter -> "net/minecraft/class_1309".equals(inter) ? targetReplaced : null
            );
            ForgeModRemapper.RemapSummary sum1 = ForgeModRemapper.remapJar(
                    modJar, srcSha, List.of("t26cache.mixins.json"), "fixed-forge-only-ctx",
                    mapper, remapper, new FmlBytecodeTransforms(),
                    Map.of(), Map.of(), Map.of(),
                    getClass().getClassLoader(), resolverReplaced, Dist.DEDICATED_SERVER
            );
            assertFalse(sum1.cacheHit());
            assertEquals(
                    "Lnet/minecraft/class_1309;artynis$forge$lambda$hurt$25(Lnet/minecraft/class_1799;)V",
                    readRefmapEntry(sum1.remappedJarPath(), "t26cache.refmap.json", "com/example/t26cache/HurtLambdaMixin", "lambda$hurt$25")
            );

            // Now hurt is reverted to vanilla (e.g. D24 fallback / D30 keep_vanilla) while Forge mod list is unchanged
            SyntheticLambdaResolver resolverReverted = new SyntheticLambdaResolver(
                    mapper, remapper,
                    moj -> "net/minecraft/world/entity/LivingEntity".equals(moj) ? forgeSrgLiving : null,
                    inter -> "net/minecraft/class_1309".equals(inter) ? targetReverted : null
            );
            ForgeModRemapper.RemapSummary sum2 = ForgeModRemapper.remapJar(
                    modJar, srcSha, List.of("t26cache.mixins.json"), "fixed-forge-only-ctx",
                    mapper, remapper, new FmlBytecodeTransforms(),
                    Map.of(), Map.of(), Map.of(),
                    getClass().getClassLoader(), resolverReverted, Dist.DEDICATED_SERVER
            );
            assertFalse(sum2.cacheHit(), "Post-patch lambda target change must invalidate cached remapped mod jar");
            assertEquals(
                    "Lnet/minecraft/class_1309;method_99901(Lnet/minecraft/class_1799;)V",
                    readRefmapEntry(sum2.remappedJarPath(), "t26cache.refmap.json", "com/example/t26cache/HurtLambdaMixin", "lambda$hurt$25")
            );

            // Changing modClassAts must also invalidate cached remapped mod jar
            List<PatchManifest.AccessTransformerEntry> ats = AccessTransformerParser.parse(
                    "public com.example.t26cache.ModHelper secretValue\n", "other_at_mod", mapper, remapper
            );
            ForgeModRemapper.RemapSummary sum3 = ForgeModRemapper.remapJar(
                    modJar, srcSha, List.of("t26cache.mixins.json"), "fixed-forge-only-ctx",
                    mapper, remapper, new FmlBytecodeTransforms(),
                    Map.of(), Map.of(), AccessTransformerParser.groupByInterClass(ats),
                    getClass().getClassLoader(), resolverReverted, Dist.DEDICATED_SERVER
            );
            assertFalse(sum3.cacheHit(), "AccessTransformer change must invalidate cached remapped mod jar");
            try (ZipFile zf = new ZipFile(sum3.remappedJarPath().toFile())) {
                ClassNode helperCn = new ClassNode();
                try (InputStream is = zf.getInputStream(zf.getEntry("com/example/t26cache/ModHelper.class"))) {
                    new ClassReader(is).accept(helperCn, 0);
                }
                FieldNode fn = helperCn.fields.get(0);
                assertTrue((fn.access & Opcodes.ACC_PUBLIC) != 0, "Updated AT must widen cached mod field to public");
            }
        } finally {
            if (prevRemapped == null) System.clearProperty("artynis.remapped.dir");
            else System.setProperty("artynis.remapped.dir", prevRemapped);
        }
    }

    /**
     * Defect C3:
     * {@code ForgeApiRemapper} keys {@code remap.stamp} and {@code eventbus.stamp} only on hardcoded
     * {@code STAMP_VERSION}, {@code Files.size(...)}, and {@code manifest.addedClasses().size()},
     * serving stale cached jars when {@code manifest.addedClasses()} changes entries at the same
     * list length or when a source jar changes content at the exact same byte size.
     */
    @Test
    void testT26CacheC3ForgeApiRemapperInvalidatesOnManifestContentAndSameSizeSourceChanges(@TempDir Path tempDir) throws Exception {
        SrgToIntermediaryMapper mapper = createSyntheticMapper(tempDir);
        Remapper remapper = mapper.createRemapper();

        Path cacheRoot = tempDir.resolve("api-cache");
        Path universalSrc = cacheRoot.resolve("downloads/forge-1.20.1-47.4.32-universal.jar");
        Path forgeClientSrc = cacheRoot.resolve("forge-client/libraries/net/minecraftforge/forge/1.20.1-47.4.32/forge-1.20.1-47.4.32-client.jar");
        Path eventBusSrc = cacheRoot.resolve("forge-client/libraries/net/minecraftforge/eventbus/6.2.33/eventbus-6.2.33.jar");

        writeSingleClassZip(universalSrc, "net/minecraftforge/common/T26UniversalDummy.class",
                buildMinimalClass("net/minecraftforge/common/T26UniversalDummy", "java/lang/Object"));

        Files.createDirectories(forgeClientSrc.getParent());
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(forgeClientSrc))) {
            for (String cls : List.of(
                    "net/minecraft/world/level/block/Block$AddedOne",
                    "net/minecraft/world/level/block/Block$AddedTwo",
                    "net/minecraft/client/server/LanServerPinger"
            )) {
                zos.putNextEntry(new ZipEntry(cls + ".class"));
                zos.write(buildMinimalClass(cls, "java/lang/Object"));
                zos.closeEntry();
            }
        }

        Path conflictsJson = tempDir.resolve("conflicts-empty.json");
        Files.writeString(conflictsJson, "{\"conflicts\":[]}", StandardCharsets.UTF_8);

        Path manifest1File = tempDir.resolve("manifest-one.json");
        Files.writeString(manifest1File, """
                {
                  "added_classes": [
                    { "moj": "net/minecraft/world/level/block/Block$AddedOne", "inter": "net/minecraft/class_2248$AddedOne", "action": "add" }
                  ],
                  "classes": []
                }
                """, StandardCharsets.UTF_8);

        Path manifest2File = tempDir.resolve("manifest-two.json");
        Files.writeString(manifest2File, """
                {
                  "added_classes": [
                    { "moj": "net/minecraft/world/level/block/Block$AddedTwo", "inter": "net/minecraft/class_2248$AddedTwo", "action": "add" }
                  ],
                  "classes": []
                }
                """, StandardCharsets.UTF_8);

        PatchManifest manifest1 = PatchManifest.load(manifest1File.toString(), conflictsJson.toString());
        PatchManifest manifest2 = PatchManifest.load(manifest2File.toString(), conflictsJson.toString());
        assertEquals(1, manifest1.addedClasses().size());
        assertEquals(1, manifest2.addedClasses().size());

        String prevCache = System.getProperty("artynis.cache.dir");
        String prevRemapped = System.getProperty("artynis.remapped.dir");
        System.setProperty("artynis.cache.dir", cacheRoot.toString());
        System.clearProperty("artynis.remapped.dir");
        try {
            ForgeApiRemapper.PreparedClasspath prep1 = ForgeApiRemapper.prepare(
                    mapper, remapper, manifest1, getClass().getClassLoader()
            );
            try (ZipFile zf = new ZipFile(prep1.remappedAddedMcClasses().toFile())) {
                assertNotNull(zf.getEntry("net/minecraft/class_2248$AddedOne.class"));
            }

            // Same addedClasses().size() == 1, different class entry -> must regenerate added-mc jar
            ForgeApiRemapper.PreparedClasspath prep2 = ForgeApiRemapper.prepare(
                    mapper, remapper, manifest2, getClass().getClassLoader()
            );
            try (ZipFile zf = new ZipFile(prep2.remappedAddedMcClasses().toFile())) {
                assertNotNull(
                        zf.getEntry("net/minecraft/class_2248$AddedTwo.class"),
                        "Changing manifest.addedClasses() content at same size must invalidate remap.stamp"
                );
                assertNull(zf.getEntry("net/minecraft/class_2248$AddedOne.class"));
            }

            // Same-byte-size source jar replacement in prepareEventBusJar -> must regenerate eventbus jar
            Files.createDirectories(eventBusSrc.getParent());
            byte[] ebBytesV1 = buildUncompressedSingleClassJar(
                    "net/minecraftforge/eventbus/T26MarkerA",
                    buildMinimalClass("net/minecraftforge/eventbus/T26MarkerA", "java/lang/Object")
            );
            byte[] ebBytesV2 = buildUncompressedSingleClassJar(
                    "net/minecraftforge/eventbus/T26MarkerB",
                    buildMinimalClass("net/minecraftforge/eventbus/T26MarkerB", "java/lang/Object")
            );
            assertEquals(ebBytesV1.length, ebBytesV2.length, "Test precondition: equal source jar byte size");

            Files.write(eventBusSrc, ebBytesV1);
            Path outEb1 = ForgeApiRemapper.prepareEventBusJar(getClass().getClassLoader());
            try (ZipFile zf = new ZipFile(outEb1.toFile())) {
                assertNotNull(zf.getEntry("net/minecraftforge/eventbus/T26MarkerA.class"));
            }

            Files.write(eventBusSrc, ebBytesV2);
            Path outEb2 = ForgeApiRemapper.prepareEventBusJar(getClass().getClassLoader());
            try (ZipFile zf = new ZipFile(outEb2.toFile())) {
                assertNotNull(
                        zf.getEntry("net/minecraftforge/eventbus/T26MarkerB.class"),
                        "Same-size source jar content change must invalidate eventbus.stamp"
                );
            }
        } finally {
            if (prevCache == null) System.clearProperty("artynis.cache.dir");
            else System.setProperty("artynis.cache.dir", prevCache);
            if (prevRemapped == null) System.clearProperty("artynis.remapped.dir");
            else System.setProperty("artynis.remapped.dir", prevRemapped);
        }
    }

    /**
     * Defect C4:
     * {@code ForgeModDiscoverer.writeCachedJijJar} checks only {@code Files.size(dst) == cand.jarBytes().length}
     * without comparing SHA-256 against {@code cand.sha256()}, returning an in-place corrupted cached
     * Jar-in-Jar file and crashing discovery with {@code ZipException}.
     */
    @Test
    @SuppressWarnings("unchecked")
    void testT26CacheC4CorruptedSameSizeCachedJijJarIsDetectedAndRegenerated(@TempDir Path tempDir) throws Exception {
        byte[] innerJarBytes = buildUncompressedSingleClassJar(
                "com/example/t26cache/EmbeddedLibMarker",
                buildMinimalClass("com/example/t26cache/EmbeddedLibMarker", "java/lang/Object")
        );
        String expectedInnerSha = ForgeModDiscoverer.sha256Bytes(innerJarBytes);

        String jarJarMeta = """
                {
                  "jars": [
                    {
                      "identifier": { "group": "com.example.t26cache", "artifact": "embedded-lib" },
                      "version": { "range": "[1.0.0,2.0.0)", "artifactVersion": "1.0.0" },
                      "path": "META-INF/jarjar/embedded-lib-1.0.0.jar",
                      "isObfuscated": false
                    }
                  ]
                }
                """;
        Path containerJar = tempDir.resolve("t26-jij-container.jar");
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(containerJar))) {
            zos.putNextEntry(new ZipEntry("META-INF/jarjar/metadata.json"));
            zos.write(jarJarMeta.getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
            zos.putNextEntry(new ZipEntry("META-INF/jarjar/embedded-lib-1.0.0.jar"));
            zos.write(innerJarBytes);
            zos.closeEntry();
        }

        Method inspectJarM = ForgeModDiscoverer.class.getDeclaredMethod("inspectJar", Path.class);
        inspectJarM.setAccessible(true);
        Method extractJijM = ForgeModDiscoverer.class.getDeclaredMethod(
                "extractAndSelectJarInJar", List.class, Path.class, List.class, Set.class
        );
        extractJijM.setAccessible(true);

        Path jijCacheDir = tempDir.resolve("remapped/jij");
        Object inspected = invokeUnwrapped(inspectJarM, containerJar);
        List<Path> firstRun = (List<Path>) invokeUnwrapped(
                extractJijM, List.of(inspected), jijCacheDir, new ArrayList<>(), new LinkedHashSet<String>()
        );
        assertEquals(1, firstRun.size());
        Path cachedJij = firstRun.get(0);
        assertEquals(expectedInnerSha, ForgeModDiscoverer.sha256File(cachedJij));

        // Corrupt cached JiJ jar in place while keeping the exact same byte size
        byte[] corruptedSameSize = new byte[innerJarBytes.length];
        Arrays.fill(corruptedSameSize, (byte) 0x55);
        Files.write(cachedJij, corruptedSameSize);
        assertEquals(innerJarBytes.length, Files.size(cachedJij));

        // Second extraction must detect SHA-256 mismatch and rewrite the cached JiJ jar cleanly
        List<Path> secondRun = (List<Path>) invokeUnwrapped(
                extractJijM, List.of(inspected), jijCacheDir, new ArrayList<>(), new LinkedHashSet<String>()
        );
        assertEquals(1, secondRun.size());
        assertEquals(
                expectedInnerSha,
                ForgeModDiscoverer.sha256File(secondRun.get(0)),
                "Corrupted same-size cached JiJ jar must be detected via SHA-256 and regenerated"
        );
    }

    /**
     * Defect C5:
     * {@code ArtynisPatchInstaller.evictStaleClassInfo} evicts {@code ClassInfo.cache} for transformed
     * target classes without evicting Sponge Mixin's static LVT cache
     * ({@code org.spongepowered.asm.util.Locals.calculatedLocalVariables}).
     * (Real-game prepared {@code MixinInfo} reload after {@code CompatManager} rules is verified
     * end-to-end under {@code KnotServer} in {@code tools/verify_task26_cache.py} Scenario E2.)
     */
    @Test
    @SuppressWarnings("unchecked")
    void testT26CacheC5SpongeMixinPreparedCacheReloadAndLocalsEviction() throws Exception {
        Class<?> localsCls = Class.forName("org.spongepowered.asm.util.Locals");
        Field lvtField = localsCls.getDeclaredField("calculatedLocalVariables");
        lvtField.setAccessible(true);
        Map<String, LocalVariableNode[]> lvtCache = (Map<String, LocalVariableNode[]>) lvtField.get(null);
        assertNotNull(lvtCache);

        String staleKey = "example/T26CacheTarget.compute(I)V";
        String untouchedKey = "example/T26UntouchedTarget.keep()V";
        lvtCache.put(staleKey, new LocalVariableNode[0]);
        lvtCache.put(untouchedKey, new LocalVariableNode[0]);
        try {
            Method evictM = ArtynisPatchInstaller.class.getDeclaredMethod("evictStaleClassInfo", Set.class);
            evictM.setAccessible(true);
            invokeUnwrapped(evictM, Set.of("example/T26CacheTarget"));

            assertFalse(
                    lvtCache.containsKey(staleKey),
                    "evictStaleClassInfo must evict stale Locals.calculatedLocalVariables entries for transformed classes"
            );
            assertTrue(lvtCache.containsKey(untouchedKey), "Unrelated Locals cache entries must remain intact");
        } finally {
            lvtCache.remove(staleKey);
            lvtCache.remove(untouchedKey);
        }
    }

    /**
     * Active verification of inspected cache paths found clean during the Task 26 cache freeze review:
     * 1) {@link CacheStamp}: detects 1-byte bit-flip, truncation, missing output, and missing stamp.
     * 2) {@link ArtynisCollisionDispatch}: invalidates {@code CALLER_IS_FABRIC_CACHE} on {@code registerForgeCodeSource}.
     * 3) {@link JarVersionLookupHandler}: caches and resolves ancestor-package & main manifest versions.
     * 4) {@link SafeClassWriter}: caches bytecode hierarchy lookups without triggering {@code Class.forName}.
     * 5) {@link MixinAutoAdapter}: re-parses {@code patchedClassesByDot} fresh on intra-class fallback reconciliation.
     */
    @Test
    void testT26CacheCleanPathsActiveAudit(@TempDir Path tempDir) throws Exception {
        // 1. CacheStamp active integrity checks
        Path outJar = tempDir.resolve("sample-out.jar");
        Path stamp = tempDir.resolve("sample-out.stamp");
        byte[] origBytes = "deterministic-jar-payload-0123456789".getBytes(StandardCharsets.UTF_8);
        Files.write(outJar, origBytes);
        Files.writeString(stamp, CacheStamp.stampFor("v1|key", outJar), StandardCharsets.UTF_8);
        assertTrue(CacheStamp.matches(stamp, "v1|key", outJar));
        assertFalse(CacheStamp.matches(stamp, "v2|key", outJar));

        byte[] bitFlipped = origBytes.clone();
        bitFlipped[10] ^= 0x01;
        Files.write(outJar, bitFlipped);
        assertFalse(CacheStamp.matches(stamp, "v1|key", outJar), "1-byte bit-flip at identical size must miss");

        // 2 & 3. ArtynisCollisionDispatch.CALLER_IS_FABRIC_CACHE + JarVersionLookupHandler.MANIFEST_CACHE
        Path probeJar = tempDir.resolve("t26-probe-code-source.jar");
        Manifest mf = new Manifest();
        mf.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
        mf.getMainAttributes().put(Attributes.Name.SPECIFICATION_VERSION, "47.4");
        Attributes pkgAttrs = new Attributes();
        pkgAttrs.put(Attributes.Name.IMPLEMENTATION_VERSION, "47.4.32-t26");
        mf.getEntries().put("com/example/t26probe/", pkgAttrs);

        ClassWriter callerCw = new ClassWriter(0);
        callerCw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, "com/example/t26probe/sub/CallerProbe", null, "java/lang/Object", null);
        MethodVisitor cmv = callerCw.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "checkFabricCaller", "()Z", null, null);
        cmv.visitCode();
        cmv.visitLdcInsn(Type.getType("Ljava/lang/Object;"));
        cmv.visitMethodInsn(
                Opcodes.INVOKESTATIC,
                "io/github/lijiahua1024/rotcennoc/kernel/bridge/ArtynisCollisionDispatch",
                "isFabricCaller",
                "(Ljava/lang/Class;)Z",
                false
        );
        cmv.visitInsn(Opcodes.IRETURN);
        cmv.visitMaxs(1, 0);
        cmv.visitEnd();
        callerCw.visitEnd();
        byte[] callerBytes = callerCw.toByteArray();

        try (JarOutputStream jos = new JarOutputStream(Files.newOutputStream(probeJar), mf)) {
            jos.putNextEntry(new JarEntry("com/example/t26probe/sub/CallerProbe.class"));
            jos.write(callerBytes);
            jos.closeEntry();
        }

        ProtectionDomain pd = new ProtectionDomain(
                new CodeSource(probeJar.toUri().toURL(), (Certificate[]) null), null
        );
        Class<?> probeCls = new ClassLoader(getClass().getClassLoader()) {
            Class<?> define() {
                return defineClass("com.example.t26probe.sub.CallerProbe", callerBytes, 0, callerBytes.length, pd);
            }
        }.define();

        assertEquals(Optional.of("47.4.32-t26"), JarVersionLookupHandler.getImplementationVersion(probeCls));
        assertEquals(Optional.of("47.4"), JarVersionLookupHandler.getSpecificationVersion(probeCls));

        Method checkCallerM = probeCls.getMethod("checkFabricCaller");
        assertTrue((Boolean) checkCallerM.invoke(null), "Unregistered CodeSource must initially cache as Fabric caller");
        ArtynisCollisionDispatch.registerForgeCodeSource(probeJar);
        assertFalse((Boolean) checkCallerM.invoke(null), "registerForgeCodeSource must clear CALLER_IS_FABRIC_CACHE");

        // 4. SafeClassWriter per-writer Meta cache
        Map<String, SafeClassWriter.Meta> metas = Map.of(
                "com/example/Base", new SafeClassWriter.Meta("java/lang/Object", false),
                "com/example/Left", new SafeClassWriter.Meta("com/example/Base", false),
                "com/example/Right", new SafeClassWriter.Meta("com/example/Base", false)
        );
        SafeClassWriter scw = new SafeClassWriter(ClassWriter.COMPUTE_FRAMES,
                SafeClassWriter.fromMetaMapAndClassLoader(metas, getClass().getClassLoader()));
        Method commonM = SafeClassWriter.class.getDeclaredMethod("getCommonSuperClass", String.class, String.class);
        commonM.setAccessible(true);
        assertEquals("com/example/Base", commonM.invoke(scw, "com/example/Left", "com/example/Right"));

        // 5. MixinAutoAdapter fresh patchedClassesByDot re-parse (no stale forgeNodes after fallback)
        ClassNode vcn = new ClassNode();
        vcn.version = Opcodes.V17;
        vcn.access = Opcodes.ACC_PUBLIC;
        vcn.name = "net/minecraft/class_1472";
        vcn.superName = "java/lang/Object";
        MethodNode vmn = new MethodNode(Opcodes.ACC_PUBLIC, "method_5992", "(Lnet/minecraft/class_1799;)Z", null, null);
        vmn.instructions.add(new VarInsnNode(Opcodes.ALOAD, 1));
        vmn.instructions.add(new FieldInsnNode(Opcodes.GETSTATIC, "net/minecraft/class_1802", "field_8868", "Lnet/minecraft/class_1792;"));
        vmn.instructions.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, "net/minecraft/class_1799", "method_31574", "(Lnet/minecraft/class_1792;)Z", false));
        vmn.instructions.add(new InsnNode(Opcodes.IRETURN));
        vcn.methods.add(vmn);

        ClassNode fcn = new ClassNode();
        fcn.version = Opcodes.V17;
        fcn.access = Opcodes.ACC_PUBLIC;
        fcn.name = "net/minecraft/class_1472";
        fcn.superName = "java/lang/Object";
        MethodNode fmn = new MethodNode(Opcodes.ACC_PUBLIC, "method_5992", "(Lnet/minecraft/class_1799;)Z", null, null);
        fmn.instructions.add(new InsnNode(Opcodes.ICONST_0));
        fmn.instructions.add(new InsnNode(Opcodes.IRETURN));
        fcn.methods.add(fmn);

        ClassWriter vCw = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        vcn.accept(vCw);
        ClassWriter fCw = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        fcn.accept(fCw);

        ClassNode mcn = new ClassNode();
        mcn.version = Opcodes.V17;
        mcn.access = Opcodes.ACC_PUBLIC;
        mcn.name = "com/example/t26probe/FallbackMixin";
        mcn.superName = "java/lang/Object";
        AnnotationNode mixAnn = new AnnotationNode(Opcodes.ASM9, AdaptModels.MIXIN_DESC);
        AdaptModels.setAnnValue(mixAnn, "value", List.of(Type.getObjectType("net/minecraft/class_1472")));
        mcn.invisibleAnnotations = new ArrayList<>(List.of(mixAnn));
        MethodNode hm = new MethodNode(Opcodes.ACC_PRIVATE, "onCheck", "(Z)Z", null, null);
        hm.instructions.add(new VarInsnNode(Opcodes.ILOAD, 1));
        hm.instructions.add(new InsnNode(Opcodes.IRETURN));
        AnnotationNode mev = new AnnotationNode(Opcodes.ASM9, AdaptModels.ME_MODIFY_EXPR_DESC);
        AdaptModels.setAnnValue(mev, "method", List.of("method_5992(Lnet/minecraft/class_1799;)Z"));
        AnnotationNode at = new AnnotationNode(Opcodes.ASM9, AdaptModels.AT_DESC);
        AdaptModels.setAnnValue(at, "value", "INVOKE");
        AdaptModels.setAnnValue(at, "target", "Lnet/minecraft/class_1799;method_31574(Lnet/minecraft/class_1792;)Z");
        AdaptModels.setAnnValue(mev, "at", List.of(at));
        hm.visibleAnnotations = new ArrayList<>(List.of(mev));
        mcn.methods.add(hm);
        ClassWriter mCw = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        mcn.accept(mCw);

        Map<String, byte[]> vMap = new HashMap<>(Map.of("net/minecraft/class_1472", vCw.toByteArray()));
        Map<String, byte[]> fMap = new HashMap<>(Map.of("net.minecraft.class_1472", fCw.toByteArray()));
        MixinAutoAdapter adapter = new MixinAutoAdapter(vMap, fMap, Map.of(), null, null, null, true);
        assertNull(adapter.adaptMixinClassBytes("probe", "probe.mixins.json", mCw.toByteArray(), AdaptModels.Refmap.empty()));
        assertTrue(adapter.fallbackManager().revertedMethods().contains("net/minecraft/class_1472#method_5992(Lnet/minecraft/class_1799;)Z"));
    }

    private static Object invokeUnwrapped(Method m, Object... args) throws Exception {
        try {
            return m.invoke(null, args);
        } catch (InvocationTargetException ite) {
            Throwable cause = ite.getCause();
            if (cause instanceof Exception ex) throw ex;
            if (cause instanceof Error err) throw err;
            throw ite;
        }
    }

    private static String readRefmapEntry(Path jarPath, String refmapPath, String mixinInternal, String key) throws IOException {
        try (ZipFile zf = new ZipFile(jarPath.toFile())) {
            ZipEntry ze = zf.getEntry(refmapPath);
            assertNotNull(ze, "Missing refmap " + refmapPath + " in " + jarPath);
            try (InputStream is = zf.getInputStream(ze)) {
                JsonObject root = JsonParser.parseString(new String(is.readAllBytes(), StandardCharsets.UTF_8)).getAsJsonObject();
                return root.getAsJsonObject("data")
                        .getAsJsonObject("named:intermediary")
                        .getAsJsonObject(mixinInternal)
                        .get(key)
                        .getAsString();
            }
        }
    }

    private static byte[] buildUncompressedSingleClassJar(String internalName, byte[] classBytes) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (ZipOutputStream zos = new ZipOutputStream(baos)) {
            CRC32 crc = new CRC32();
            crc.update(classBytes);
            ZipEntry ze = new ZipEntry(internalName + ".class");
            ze.setMethod(ZipEntry.STORED);
            ze.setSize(classBytes.length);
            ze.setCompressedSize(classBytes.length);
            ze.setCrc(crc.getValue());
            ze.setTime(1700000000000L);
            zos.putNextEntry(ze);
            zos.write(classBytes);
            zos.closeEntry();
        }
        return baos.toByteArray();
    }
}
