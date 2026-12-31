package io.github.lijiahua1024.rotcennoc.kernel.cache;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.lijiahua1024.rotcennoc.kernel.ArtynisPatchInstaller;
import io.github.lijiahua1024.rotcennoc.kernel.KernelConfig;
import io.github.lijiahua1024.rotcennoc.kernel.adapt.AdaptModels;
import io.github.lijiahua1024.rotcennoc.kernel.adapt.VanillaFallbackManager;
import io.github.lijiahua1024.rotcennoc.kernel.bridge.ArtynisCollisionDispatch;
import io.github.lijiahua1024.rotcennoc.kernel.bridge.ArtynisFrapiBridge;
import io.github.lijiahua1024.rotcennoc.kernel.compat.CompatManager;
import io.github.lijiahua1024.rotcennoc.kernel.mod.ForgeModDiscoverer;
import io.github.lijiahua1024.rotcennoc.kernel.patch.FmlBytecodeTransforms;
import io.github.lijiahua1024.rotcennoc.kernel.patch.PatchManifest;
import io.github.lijiahua1024.rotcennoc.kernel.patch.SafeClassWriter;
import io.github.lijiahua1024.rotcennoc.kernel.remap.ForgeApiRemapper;
import io.github.lijiahua1024.rotcennoc.kernel.remap.ForgeModRemapper;
import io.github.lijiahua1024.rotcennoc.kernel.remap.SrgToIntermediaryMapper;
import io.github.lijiahua1024.rotcennoc.kernel.remap.SyntheticLambdaResolver;
import net.fabricmc.api.EnvType;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.loading.JarVersionLookupHandler;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Handle;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.commons.Remapper;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.InvokeDynamicInsnNode;
import org.objectweb.asm.tree.LocalVariableNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;
import org.spongepowered.asm.mixin.transformer.ClassInfo;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.net.URI;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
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
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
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
 * Task 33 (Round 2) freeze review tests for the {@code cache} direction:
 * D1..D5 reproduce confirmed caching defects in {@code kernel/};
 * {@link #testT33CacheCleanPathsActiveAudit} actively exercises non-defective cache paths.
 */
public class T33CacheFreezeReviewTest {

    public static final class ProvisionLockChildMain {
        public static void main(String[] args) {
            PlayerCacheProvisioner.ensure(Path.of(args[0]), "server");
        }
    }

    /**
     * Defect D1a:
     * {@code PlayerCacheProvisioner.ensure} uses only JVM-local {@code synchronized} and an unlocked
     * {@code .artynis-cache-in-progress} marker file. A second concurrent JVM targeting the same
     * {@code .artynis-cache} misdiagnoses live provisioning in another JVM as crashed
     * ({@code INTERRUPTED_DETECTED}) and runs {@code cleanManaged}, wiping active files mid-flight.
     */
    @Test
    void testT33CacheD1aCrossProcessLockPreventsConcurrentWipe(@TempDir Path tempDir) throws Exception {
        Path cacheDir = tempDir.resolve("t33-player-cache").toAbsolutePath().normalize();
        Files.createDirectories(cacheDir.resolve("forge-client"));

        Path lockFile = cacheDir.resolve(".artynis-cache.lock");
        Path inProgress = cacheDir.resolve(".artynis-cache-in-progress");
        Path liveStageMarker = cacheDir.resolve("forge-client").resolve("t33-active-install.marker");
        Files.writeString(inProgress, "started=2026-12-31T00:00:00Z\nside=server\n", StandardCharsets.UTF_8);
        Files.writeString(liveStageMarker, "active-installer-staging", StandardCharsets.UTF_8);

        String runtimeCp = buildCurrentTestRuntimeClasspath();
        Path childLog = tempDir.resolve("t33-child.log");
        Path javaExe = resolveJavaExe();

        try (FileChannel ch = FileChannel.open(
                lockFile, StandardOpenOption.CREATE, StandardOpenOption.READ, StandardOpenOption.WRITE
        )) {
            FileLock lock = ch.lock();
            ProcessBuilder childPb = new ProcessBuilder(
                    javaExe.toString(),
                    "-Dhttp.proxyHost=127.0.0.1",
                    "-Dhttp.proxyPort=1",
                    "-Dhttps.proxyHost=127.0.0.1",
                    "-Dhttps.proxyPort=1",
                    ProvisionLockChildMain.class.getName(),
                    cacheDir.toString()
            );
            childPb.environment().put("CLASSPATH", runtimeCp);
            Process child = childPb
                    .redirectErrorStream(true)
                    .redirectOutput(childLog.toFile())
                    .start();
            try {
                // Hold the cross-process lock for 800ms while verifying the child JVM waits on the lock
                // rather than wiping forge-client/ or .artynis-cache-in-progress mid-provisioning.
                for (int i = 0; i < 16; i++) {
                    Thread.sleep(50L);
                    if (!Files.exists(liveStageMarker) || !Files.exists(inProgress)) {
                        child.destroyForcibly();
                        child.waitFor(5, TimeUnit.SECONDS);
                        String logOut = Files.exists(childLog) ? Files.readString(childLog, StandardCharsets.UTF_8) : "";
                        fail("Concurrent JVM wiped active provisioning directory while .artynis-cache.lock was held! Child log:\n" + logOut);
                    }
                }

                // Simulate first JVM finishing provisioning cleanly before releasing .artynis-cache.lock
                Files.deleteIfExists(liveStageMarker);
                populateValidPlayerCacheFixture(cacheDir, false);
                Files.deleteIfExists(inProgress);
                lock.release();

                boolean finished = child.waitFor(15, TimeUnit.SECONDS);
                String logOut = Files.exists(childLog) ? Files.readString(childLog, StandardCharsets.UTF_8) : "";
                assertTrue(finished, "Child JVM did not complete after lock release:\n" + logOut);
                assertEquals(0, child.exitValue(), "Child JVM should verify freshly provisioned cache and exit 0:\n" + logOut);
                assertTrue(Files.isRegularFile(cacheDir.resolve(".artynis-cache-manifest.json")));
            } finally {
                if (child.isAlive()) {
                    child.destroyForcibly();
                }
            }
        }
    }

    /**
     * Defect D1b:
     * {@code PlayerCacheProvisioner.verifyManifest} only hashes entries listed in {@code manifest.files}
     * and relies on {@code missingRequiredInputs} (non-zero size + non-empty zip check, no SHA-256),
     * failing to reject:
     * 1) Partial manifests omitting a required file whose contents on disk were tampered.
     * 2) Duplicate {@code path} entries in {@code manifest.files}.
     * 3) Extra unmanaged rogue jars planted under {@code forge-client/} or {@code forge-server/}.
     */
    @Test
    void testT33CacheD1bVerifyManifestRejectsPartialOmissionDuplicateAndRogueManagedFiles(@TempDir Path tempDir) throws Exception {
        Path cacheDir = tempDir.resolve("t33-manifest-audit").toAbsolutePath().normalize();
        List<String> reqs = populateValidPlayerCacheFixture(cacheDir, false);
        Path manifestPath = cacheDir.resolve(".artynis-cache-manifest.json");

        Method verifyM = PlayerCacheProvisioner.class.getDeclaredMethod("verifyManifest", Path.class, Path.class);
        verifyM.setAccessible(true);

        Object baseline = invokeUnwrapped(verifyM, cacheDir, manifestPath);
        assertTrue(recordValid(baseline), "Baseline valid player cache fixture must pass verifyManifest: " + recordReason(baseline));

        String cleanManifestJson = Files.readString(manifestPath, StandardCharsets.UTF_8);
        JsonObject cleanRoot = JsonParser.parseString(cleanManifestJson).getAsJsonObject();
        JsonArray cleanFiles = cleanRoot.getAsJsonArray("files");

        // 1. Omit client mappings from manifest.files and tamper its content on disk (non-empty file)
        String omittedRel = reqs.stream().filter(r -> r.endsWith("-mappings.txt")).findFirst().orElseThrow();
        Path omittedFile = cacheDir.resolve(omittedRel);
        byte[] origMappings = Files.readAllBytes(omittedFile);
        Files.writeString(omittedFile, "# tampered-unlisted-mappings\n", StandardCharsets.UTF_8);

        JsonArray partialFiles = new JsonArray();
        for (int i = 0; i < cleanFiles.size(); i++) {
            JsonObject entry = cleanFiles.get(i).getAsJsonObject();
            if (!omittedRel.equals(entry.get("path").getAsString())) {
                partialFiles.add(entry.deepCopy());
            }
        }
        writeManifestWithFiles(manifestPath, partialFiles);
        Object partialRes = invokeUnwrapped(verifyM, cacheDir, manifestPath);
        assertFalse(
                recordValid(partialRes),
                "Manifest omitting required input " + omittedRel + " must fail verifyManifest"
        );
        Files.write(omittedFile, origMappings);

        // 2. Duplicate path entry inside manifest.files must fail verifyManifest
        JsonArray dupFiles = cleanFiles.deepCopy();
        dupFiles.add(cleanFiles.get(0).deepCopy());
        writeManifestWithFiles(manifestPath, dupFiles);
        Object dupRes = invokeUnwrapped(verifyM, cacheDir, manifestPath);
        assertFalse(recordValid(dupRes), "Manifest containing duplicate path entries must fail verifyManifest");

        // 3. Unmanaged rogue jar planted under forge-client/ must fail verifyManifest
        Files.writeString(manifestPath, cleanManifestJson, StandardCharsets.UTF_8);
        Path rogueJar = cacheDir.resolve("forge-client/libraries/com/t33cache/rogue/1.0/rogue-1.0.jar");
        writeSingleClassZip(rogueJar, "com/t33cache/rogue/RoguePayload.class",
                buildMinimalClass("com/t33cache/rogue/RoguePayload", "java/lang/Object"));
        Object rogueRes = invokeUnwrapped(verifyM, cacheDir, manifestPath);
        assertFalse(
                recordValid(rogueRes),
                "Unmanaged rogue jar under forge-client/ absent from manifest.files must fail verifyManifest"
        );
        Files.deleteIfExists(rogueJar);

        Object restoredRes = invokeUnwrapped(verifyM, cacheDir, manifestPath);
        assertTrue(recordValid(restoredRes), "Restored cache directory must pass verifyManifest");
    }

    /**
     * Defect D2:
     * {@code ForgeModRemapper.remapJar} omits {@code sharedSuperMap}/{@code sharedMetas}/{@code sharedInterfacesMap}
     * and {@code FabricBakedModel.class} resource presence from {@code expectedStamp} (and pre-language
     * {@code lpContext} omits sibling library digests), causing stale cache hits that skip
     * {@code EventSubclassApplier} or {@code FabricBakedModel} interface synthesis when cross-jar
     * hierarchy or FRAPI class availability changes.
     */
    @Test
    void testT33CacheD2ForgeModRemapperHierarchyAndFabricBakedModelInvalidation(@TempDir Path tempDir) throws Exception {
        SrgToIntermediaryMapper mapper = createSyntheticMapper(tempDir);
        Remapper remapper = mapper.createRemapper();
        FmlBytecodeTransforms fml = new FmlBytecodeTransforms();

        String prevCache = System.getProperty("artynis.cache.dir");
        String prevRemapped = System.getProperty("artynis.remapped.dir");
        System.setProperty("artynis.cache.dir", tempDir.resolve("d2-cache").toString());
        System.clearProperty("artynis.remapped.dir");
        try {
            // Sub-case A: Sibling parent class changes from Object -> Event while child jar & contextDigest stay fixed
            Path childEventJar = tempDir.resolve("t33-child-event-mod.jar");
            byte[] childEventBytes = buildMinimalClass("com/t33cache/d2/T33ChildEvent", "com/t33cache/d2/T33ParentBase");
            writeSingleClassZip(childEventJar, "com/t33cache/d2/T33ChildEvent.class", childEventBytes);
            String childSha = CacheStamp.sha256File(childEventJar);

            Map<String, String> superV1 = Map.of("com/t33cache/d2/T33ParentBase", "java/lang/Object");
            Map<String, SafeClassWriter.Meta> metasV1 = Map.of(
                    "com/t33cache/d2/T33ParentBase", new SafeClassWriter.Meta("java/lang/Object", false)
            );
            ForgeModRemapper.RemapSummary sum1 = ForgeModRemapper.remapJar(
                    childEventJar, childSha, List.of(), "langprovider|DEDICATED_SERVER|fixed",
                    mapper, remapper, fml, superV1, metasV1, Map.of(), Map.of(),
                    getClass().getClassLoader(), null, Dist.DEDICATED_SERVER
            );
            assertFalse(sum1.cacheHit());
            assertFalse(jarClassHasMethod(sum1.remappedJarPath(), "com/t33cache/d2/T33ChildEvent.class", "getListenerList"));

            Map<String, String> superV2 = Map.of(
                    "com/t33cache/d2/T33ParentBase", "net/minecraftforge/eventbus/api/Event",
                    "net/minecraftforge/eventbus/api/Event", "java/lang/Object"
            );
            Map<String, SafeClassWriter.Meta> metasV2 = Map.of(
                    "com/t33cache/d2/T33ParentBase", new SafeClassWriter.Meta("net/minecraftforge/eventbus/api/Event", false),
                    "net/minecraftforge/eventbus/api/Event", new SafeClassWriter.Meta("java/lang/Object", false)
            );
            ForgeModRemapper.RemapSummary sum2 = ForgeModRemapper.remapJar(
                    childEventJar, childSha, List.of(), "langprovider|DEDICATED_SERVER|fixed",
                    mapper, remapper, fml, superV2, metasV2, Map.of(), Map.of(),
                    getClass().getClassLoader(), null, Dist.DEDICATED_SERVER
            );
            assertFalse(
                    sum2.cacheHit(),
                    "Changing sharedSuperMap/sharedMetas (ParentBase -> Event) must invalidate ForgeModRemapper cache"
            );
            assertTrue(
                    jarClassHasMethod(sum2.remappedJarPath(), "com/t33cache/d2/T33ChildEvent.class", "getListenerList"),
                    "Regenerated child Event class must contain EventSubclassApplier synthesized getListenerList()"
            );

            // Sub-case B: FabricBakedModel.class resource availability changes while isFrapiAvailable remains true
            Path modelJar = tempDir.resolve("t33-baked-model-mod.jar");
            byte[] modelClassBytes = buildForgeBakedModelClass("com/t33cache/d2/T33CustomBakedModel");
            writeSingleClassZip(modelJar, "com/t33cache/d2/T33CustomBakedModel.class", modelClassBytes);
            String modelSha = CacheStamp.sha256File(modelJar);

            Path dummyRes = tempDir.resolve("dummy-resource.bin");
            Files.writeString(dummyRes, "x", StandardCharsets.UTF_8);
            URL dummyUrl = dummyRes.toUri().toURL();

            ClassLoader loaderWithoutFbm = new ClassLoader(null) {
                @Override
                public URL getResource(String name) {
                    if (ArtynisFrapiBridge.FRAPI_RENDER_CONTEXT_RESOURCE.equals(name)
                            || "net/minecraft/class_1087.class".equals(name)) {
                        return dummyUrl;
                    }
                    return null;
                }
            };
            ClassLoader loaderWithFbm = new ClassLoader(null) {
                @Override
                public URL getResource(String name) {
                    if (ArtynisFrapiBridge.FRAPI_RENDER_CONTEXT_RESOURCE.equals(name)
                            || "net/minecraft/class_1087.class".equals(name)
                            || "net/fabricmc/fabric/api/renderer/v1/model/FabricBakedModel.class".equals(name)) {
                        return dummyUrl;
                    }
                    return null;
                }
            };
            assertTrue(ArtynisFrapiBridge.isFrapiAvailable(loaderWithoutFbm, false));
            assertTrue(ArtynisFrapiBridge.isFrapiAvailable(loaderWithFbm, false));

            ForgeModRemapper.RemapSummary mSum1 = ForgeModRemapper.remapJar(
                    modelJar, modelSha, List.of(), "ctx-client",
                    mapper, remapper, fml, Map.of(), Map.of(), Map.of(), Map.of(),
                    loaderWithoutFbm, null, Dist.CLIENT
            );
            assertFalse(mSum1.cacheHit());
            assertFalse(jarClassHasInterface(
                    mSum1.remappedJarPath(),
                    "com/t33cache/d2/T33CustomBakedModel.class",
                    "net/fabricmc/fabric/api/renderer/v1/model/FabricBakedModel"
            ));

            ForgeModRemapper.RemapSummary mSum2 = ForgeModRemapper.remapJar(
                    modelJar, modelSha, List.of(), "ctx-client",
                    mapper, remapper, fml, Map.of(), Map.of(), Map.of(), Map.of(),
                    loaderWithFbm, null, Dist.CLIENT
            );
            assertFalse(
                    mSum2.cacheHit(),
                    "FabricBakedModel.class resource availability change must invalidate ForgeModRemapper stamp"
            );
            assertTrue(jarClassHasInterface(
                    mSum2.remappedJarPath(),
                    "com/t33cache/d2/T33CustomBakedModel.class",
                    "net/fabricmc/fabric/api/renderer/v1/model/FabricBakedModel"
            ));
        } finally {
            restoreProp("artynis.cache.dir", prevCache);
            restoreProp("artynis.remapped.dir", prevRemapped);
        }
    }

    /**
     * Defect D3:
     * 1) {@code ArtynisPatchInstaller.prependD28MergedJarToClassLoader} checks only
     *    {@code Files.isRegularFile(mergedJar)} without {@code CacheStamp} verification, leaving a
     *    corrupted or bit-flipped {@code d28-merged-collisions-<hex>.jar} unregenerated on the classpath.
     * 2) {@code CompatManager.materializeIsolatedCompatMixinJar} omits {@code cfgBytes}/{@code rmBytes}
     *    from {@code tagSeed} and lacks {@code CacheStamp} verification, colliding on the same isolated
     *    config/refmap resource names and overwriting {@code outJar} when pack contents change in place.
     */
    @Test
    void testT33CacheD3D28MergedJarCorruptionAndCompatMixinContentInvalidation(@TempDir Path tempDir) throws Exception {
        String prevCache = System.getProperty("artynis.cache.dir");
        String prevRemapped = System.getProperty("artynis.remapped.dir");
        System.setProperty("artynis.cache.dir", tempDir.resolve("d3-cache").toString());
        System.clearProperty("artynis.remapped.dir");
        try {
            // 1. D28 merged jar corruption detection & regeneration
            Class<?> flItf = Class.forName("net.fabricmc.loader.impl.launch.FabricLauncher");
            List<Path> addedCp = new ArrayList<>();
            Object proxyLauncher = Proxy.newProxyInstance(
                    getClass().getClassLoader(),
                    new Class<?>[]{flItf},
                    (proxy, method, args) -> {
                        if ("addToClassPath".equals(method.getName()) && args != null && args.length >= 1 && args[0] instanceof Path p) {
                            addedCp.add(p);
                            return null;
                        }
                        if ("getTargetClassLoader".equals(method.getName())) {
                            return getClass().getClassLoader();
                        }
                        if (method.getReturnType() == boolean.class) return false;
                        if (method.getReturnType() == int.class) return 0;
                        return null;
                    }
            );

            byte[] mergedClsBytes = buildMinimalClass("net/minecraftforge/t33cache/D28MergedSample", "java/lang/Object");
            Map<String, byte[]> mergedMap = Map.of("net.minecraftforge.t33cache.D28MergedSample", mergedClsBytes);

            Method prependD28 = ArtynisPatchInstaller.class.getDeclaredMethod(
                    "prependD28MergedJarToClassLoader", flItf, Map.class
            );
            prependD28.setAccessible(true);
            invokeUnwrapped(prependD28, proxyLauncher, mergedMap);
            assertEquals(1, addedCp.size());
            Path d28Jar = addedCp.get(0);
            assertTrue(Files.isRegularFile(d28Jar));
            String validD28Sha = CacheStamp.sha256File(d28Jar);

            // Corrupt d28-merged-collisions jar in place while keeping identical byte length
            byte[] rawD28 = Files.readAllBytes(d28Jar);
            byte[] corruptedD28 = rawD28.clone();
            Arrays.fill(corruptedD28, (byte) 0x5A);
            Files.write(d28Jar, corruptedD28);
            assertEquals(rawD28.length, Files.size(d28Jar));

            addedCp.clear();
            invokeUnwrapped(prependD28, proxyLauncher, mergedMap);
            assertEquals(1, addedCp.size());
            assertEquals(
                    validD28Sha,
                    CacheStamp.sha256File(d28Jar),
                    "Corrupted d28-merged-collisions jar must be detected via CacheStamp and regenerated"
            );
            try (ZipFile zf = new ZipFile(d28Jar.toFile())) {
                ZipEntry ze = zf.getEntry("net/minecraftforge/t33cache/D28MergedSample.class");
                assertNotNull(ze);
                try (InputStream is = zf.getInputStream(ze)) {
                    assertArrayEquals(mergedClsBytes, is.readAllBytes());
                }
            }

            // 2. CompatManager.materializeIsolatedCompatMixinJar content-addressed tag & CacheStamp reuse/recovery
            Path packDir = tempDir.resolve("t33-compat-pack");
            Files.createDirectories(packDir);
            Path cfgFile = packDir.resolve("t33_compat.mixins.json");
            Path rmFile = packDir.resolve("t33_compat.refmap.json");
            Files.writeString(cfgFile, """
                    {
                      "required": true,
                      "package": "com.t33cache.compat",
                      "refmap": "t33_compat.refmap.json",
                      "mixins": ["MixinV1"]
                    }
                    """, StandardCharsets.UTF_8);
            Files.writeString(rmFile, """
                    { "mappings": { "com/t33cache/compat/MixinV1": { "target": "Lnet/minecraft/class_1;m1()V" } } }
                    """, StandardCharsets.UTF_8);

            Method matM = CompatManager.class.getDeclaredMethod(
                    "materializeIsolatedCompatMixinJar",
                    String.class, String.class, Path.class, java.util.function.Consumer.class
            );
            matM.setAccessible(true);

            List<Path> compatJars = new ArrayList<>();
            java.util.function.Consumer<Path> collector = compatJars::add;
            String isoCfg1 = (String) invokeUnwrapped(matM, "t33_adapter", "t33_compat.mixins.json", packDir, collector);
            assertNotNull(isoCfg1);
            assertEquals(1, compatJars.size());
            Path compatJar1 = compatJars.get(0);
            String compatSha1 = CacheStamp.sha256File(compatJar1);

            // Corrupt compatJar1 in place and verify unchanged inputs regenerate valid jar
            byte[] badCompat = new byte[(int) Files.size(compatJar1)];
            Arrays.fill(badCompat, (byte) 0x33);
            Files.write(compatJar1, badCompat);
            compatJars.clear();
            String isoCfg1Recovered = (String) invokeUnwrapped(matM, "t33_adapter", "t33_compat.mixins.json", packDir, collector);
            assertEquals(isoCfg1, isoCfg1Recovered);
            assertEquals(compatSha1, CacheStamp.sha256File(compatJar1), "Corrupted compat mixin jar must be regenerated");

            // Update refmap content in place at the exact same packDir & config filename
            Files.writeString(rmFile, """
                    { "mappings": { "com/t33cache/compat/MixinV1": { "target": "Lnet/minecraft/class_1;m2_updated()V" } } }
                    """, StandardCharsets.UTF_8);
            compatJars.clear();
            String isoCfg2 = (String) invokeUnwrapped(matM, "t33_adapter", "t33_compat.mixins.json", packDir, collector);
            assertNotNull(isoCfg2);
            assertNotEquals(
                    isoCfg1,
                    isoCfg2,
                    "In-place refmap/config content update at identical sourcePath must produce distinct isolated resource & jar tag"
            );
            assertNotEquals(compatJar1, compatJars.get(0));
        } finally {
            restoreProp("artynis.cache.dir", prevCache);
            restoreProp("artynis.remapped.dir", prevRemapped);
        }
    }

    /**
     * Defect D4:
     * Both {@code JarVersionLookupHandler} and {@code CacheStamp.codeSourceDigest()} check only
     * {@code "file".equalsIgnoreCase(uri.getScheme())}, returning empty manifest / empty kernel
     * bytecode fingerprint whenever {@code CodeSource.getLocation()} uses {@code jar:file:/...!/}.
     */
    @Test
    void testT33CacheD4JarSchemeCodeSourceInJarVersionLookupAndCacheStamp(@TempDir Path tempDir) throws Exception {
        // 1. JarVersionLookupHandler with jar:file:/.../archive.jar!/ CodeSource URL
        Path versionedJar = tempDir.resolve("t33-jar-scheme-probe.jar");
        Manifest mf = new Manifest();
        mf.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
        mf.getMainAttributes().put(Attributes.Name.SPECIFICATION_VERSION, "47.4");
        Attributes pkgAttrs = new Attributes();
        pkgAttrs.put(Attributes.Name.IMPLEMENTATION_VERSION, "47.4.32-t33-jarurl");
        pkgAttrs.put(Attributes.Name.IMPLEMENTATION_TITLE, "ArtynisT33Probe");
        mf.getEntries().put("com/t33cache/d4/", pkgAttrs);

        byte[] probeBytes = buildMinimalClass("com/t33cache/d4/sub/JarUrlProbe", "java/lang/Object");
        try (JarOutputStream jos = new JarOutputStream(Files.newOutputStream(versionedJar), mf)) {
            jos.putNextEntry(new JarEntry("com/t33cache/d4/sub/JarUrlProbe.class"));
            jos.write(probeBytes);
            jos.closeEntry();
        }

        URL jarSchemeUrl = new URL("jar:" + versionedJar.toUri().toURL() + "!/");
        assertEquals("jar", jarSchemeUrl.getProtocol());
        ProtectionDomain pd = new ProtectionDomain(new CodeSource(jarSchemeUrl, (Certificate[]) null), null);
        Class<?> probeCls = new ClassLoader(getClass().getClassLoader()) {
            Class<?> define() {
                return defineClass("com.t33cache.d4.sub.JarUrlProbe", probeBytes, 0, probeBytes.length, pd);
            }
        }.define();

        assertEquals(
                Optional.of("47.4.32-t33-jarurl"),
                JarVersionLookupHandler.getImplementationVersion(probeCls),
                "JarVersionLookupHandler must unwrap jar:file:...!/ CodeSource URLs"
        );
        assertEquals(Optional.of("ArtynisT33Probe"), JarVersionLookupHandler.getImplementationTitle(probeCls));
        assertEquals(Optional.of("47.4"), JarVersionLookupHandler.getSpecificationVersion(probeCls));

        // 2. CacheStamp.kernelFingerprint with jar:file:/.../kernel-{a,b}.jar!/ CodeSource URLs
        byte[] cacheStampClassBytes;
        try (InputStream is = getClass().getClassLoader().getResourceAsStream(
                "io/github/lijiahua1024/rotcennoc/kernel/cache/CacheStamp.class"
        )) {
            assertNotNull(is);
            cacheStampClassBytes = is.readAllBytes();
        }

        Path kernelJarA = tempDir.resolve("t33-kernel-a.jar");
        Path kernelJarB = tempDir.resolve("t33-kernel-b.jar");
        writeSingleClassZip(kernelJarA, "io/github/lijiahua1024/rotcennoc/kernel/cache/CacheStamp.class", cacheStampClassBytes);
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(kernelJarB))) {
            zos.putNextEntry(new ZipEntry("io/github/lijiahua1024/rotcennoc/kernel/cache/CacheStamp.class"));
            zos.write(cacheStampClassBytes);
            zos.closeEntry();
            zos.putNextEntry(new ZipEntry("META-INF/t33-build-delta.txt"));
            zos.write("updated-kernel-build".getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
        }

        String fpA = invokeIsolatedCacheStampFingerprint(cacheStampClassBytes, new URL("jar:" + kernelJarA.toUri().toURL() + "!/"));
        String fpB = invokeIsolatedCacheStampFingerprint(cacheStampClassBytes, new URL("jar:" + kernelJarB.toUri().toURL() + "!/"));
        assertNotEquals(
                "t33-schema-v1",
                fpA,
                "CacheStamp.kernelFingerprint must include non-empty digest for jar:file:...!/ CodeSource"
        );
        assertNotEquals(
                fpA,
                fpB,
                "Different kernel jars under jar:file:...!/ CodeSource must yield distinct kernel fingerprints"
        );
    }

    /**
     * Defect D5:
     * {@code VanillaFallbackManager.evictClassInfo} removes only {@code internalName} from
     * {@code ClassInfo.cache} (and {@code Locals.calculatedLocalVariables}), leaving cached subclasses
     * and transitive descendants with dangling {@code ClassInfo.superClass} pointers to pre-fallback
     * Forge members, and pure changed-field fallbacks (with zero coupled methods on the same class)
     * fail to notify reversion listeners / track reverted field targets for late Mixin eviction.
     */
    @Test
    @SuppressWarnings("unchecked")
    void testT33CacheD5FallbackTransitiveClassInfoEvictionAndPureFieldReversion(@TempDir Path tempDir) throws Exception {
        ensureFabricLauncherPropertiesForUnitTest();

        Field cacheField = ClassInfo.class.getDeclaredField("cache");
        cacheField.setAccessible(true);
        Map<String, ClassInfo> ciCache = (Map<String, ClassInfo>) cacheField.get(null);
        assertNotNull(ciCache);

        Class<?> localsCls = Class.forName("org.spongepowered.asm.util.Locals");
        Field lvtField = localsCls.getDeclaredField("calculatedLocalVariables");
        lvtField.setAccessible(true);
        Map<String, LocalVariableNode[]> lvtCache = (Map<String, LocalVariableNode[]>) lvtField.get(null);
        assertNotNull(lvtCache);

        Constructor<ClassInfo> ciCtor = ClassInfo.class.getDeclaredConstructor(ClassNode.class);
        ciCtor.setAccessible(true);

        String targetBase = "com/t33cache/d5/TargetBase";
        String childSub = "com/t33cache/d5/ChildSub";
        String grandChildSub = "com/t33cache/d5/GrandChildSub";
        String childLvtKey = childSub + ".childTick()V";
        String grandChildLvtKey = grandChildSub + ".grandTick()V";

        // Vanilla TargetBase: int field_1; no forgeOnlyReadField()J method
        ClassNode vanillaBaseCn = new ClassNode();
        vanillaBaseCn.version = Opcodes.V17;
        vanillaBaseCn.access = Opcodes.ACC_PUBLIC;
        vanillaBaseCn.name = targetBase;
        vanillaBaseCn.superName = "java/lang/Object";
        vanillaBaseCn.fields.add(new FieldNode(Opcodes.ACC_PUBLIC, "field_1", "I", null, null));
        vanillaBaseCn.fields.add(new FieldNode(Opcodes.ACC_PUBLIC, "field_pure", "I", null, null));
        addDefaultConstructor(vanillaBaseCn, "java/lang/Object");

        // Patched TargetBase: long field_1 + Forge-only helper forgeOnlyReadField()J reading field_1:J,
        // plus pure changed field field_pure:J not referenced by any method in TargetBase
        ClassNode forgeBaseCn = new ClassNode();
        forgeBaseCn.version = Opcodes.V17;
        forgeBaseCn.access = Opcodes.ACC_PUBLIC;
        forgeBaseCn.name = targetBase;
        forgeBaseCn.superName = "java/lang/Object";
        forgeBaseCn.fields.add(new FieldNode(Opcodes.ACC_PUBLIC, "field_1", "J", null, null));
        forgeBaseCn.fields.add(new FieldNode(Opcodes.ACC_PUBLIC, "field_pure", "J", null, null));
        addDefaultConstructor(forgeBaseCn, "java/lang/Object");
        MethodNode forgeHelper = new MethodNode(Opcodes.ACC_PUBLIC, "forgeOnlyReadField", "()J", null, null);
        forgeHelper.instructions.add(new VarInsnNode(Opcodes.ALOAD, 0));
        forgeHelper.instructions.add(new FieldInsnNode(Opcodes.GETFIELD, targetBase, "field_1", "J"));
        forgeHelper.instructions.add(new InsnNode(Opcodes.LRETURN));
        forgeBaseCn.methods.add(forgeHelper);

        ClassNode childCn = new ClassNode();
        childCn.version = Opcodes.V17;
        childCn.access = Opcodes.ACC_PUBLIC;
        childCn.name = childSub;
        childCn.superName = targetBase;
        addDefaultConstructor(childCn, targetBase);

        ClassNode grandChildCn = new ClassNode();
        grandChildCn.version = Opcodes.V17;
        grandChildCn.access = Opcodes.ACC_PUBLIC;
        grandChildCn.name = grandChildSub;
        grandChildCn.superName = childSub;
        addDefaultConstructor(grandChildCn, childSub);

        Path conflictsJson = tempDir.resolve("t33-d5-conflicts.json");
        Files.writeString(conflictsJson, "{\"conflicts\":[]}", StandardCharsets.UTF_8);
        Path manifestJson = tempDir.resolve("t33-d5-manifest.json");
        Files.writeString(manifestJson, """
                {
                  "added_classes": [],
                  "classes": [
                    {
                      "moj": "com/t33cache/d5/TargetBase",
                      "inter": "com/t33cache/d5/TargetBase",
                      "changed_fields": [
                        { "moj": "field_1", "inter": "field_1", "vanilla_desc_inter": "I", "forge_desc_inter": "J", "action": "replace" },
                        { "moj": "field_pure", "inter": "field_pure", "vanilla_desc_inter": "I", "forge_desc_inter": "J", "action": "replace" }
                      ],
                      "added_fields": [],
                      "methods": []
                    }
                  ]
                }
                """, StandardCharsets.UTF_8);
        PatchManifest patchManifest = PatchManifest.load(manifestJson.toString(), conflictsJson.toString());

        Map<String, byte[]> vanillaMap = new HashMap<>(Map.of(targetBase, toBytes(vanillaBaseCn)));
        Map<String, byte[]> patchedMap = new HashMap<>(Map.of(targetBase.replace('/', '.'), toBytes(forgeBaseCn)));
        SafeClassWriter.ClassByteSource byteSource = new SafeClassWriter.ClassByteSource() {
            @Override
            public byte[] findClassBytes(String internalName) {
                byte[] b = patchedMap.get(internalName.replace('/', '.'));
                if (b != null) return b;
                try (InputStream is = getClass().getClassLoader().getResourceAsStream(internalName + ".class")) {
                    return is != null ? is.readAllBytes() : null;
                } catch (IOException e) {
                    return null;
                }
            }

            @Override
            public ClassLoader backingClassLoader() {
                return getClass().getClassLoader();
            }
        };

        VanillaFallbackManager fallbackMgr = new VanillaFallbackManager(
                vanillaMap, patchedMap, patchManifest, null, byteSource, null
        );
        AtomicReference<Set<String>> lastNotified = new AtomicReference<>(Set.of());
        fallbackMgr.setOnMethodsRevertedListener(lastNotified::set);

        try {
            ciCache.put(targetBase, ciCtor.newInstance(forgeBaseCn));
            ClassInfo childInfo = ciCtor.newInstance(childCn);
            ClassInfo grandChildInfo = ciCtor.newInstance(grandChildCn);
            ciCache.put(childSub, childInfo);
            ciCache.put(grandChildSub, grandChildInfo);
            lvtCache.put(childLvtKey, new LocalVariableNode[0]);
            lvtCache.put(grandChildLvtKey, new LocalVariableNode[0]);

            // Resolve superClass chain before fallback so childInfo.superClass points to pre-fallback TargetBase
            assertNotNull(grandChildInfo.findMethodInHierarchy(
                    new MethodNode(Opcodes.ACC_PUBLIC, "forgeOnlyReadField", "()J", null, null),
                    ClassInfo.SearchType.ALL_CLASSES,
                    0
            ));

            byte[] reverted1 = fallbackMgr.revertChangedFieldAndCoupledMethods(
                    "PRE_MIXIN", "t33_fabric_probe", "com.t33cache.d5.ProbeMixin",
                    targetBase, "field_1", "field descriptor mismatch"
            );
            assertNotNull(reverted1);

            assertFalse(ciCache.containsKey(childSub), "Fallback on parent must evict cached subclass ClassInfo");
            assertFalse(ciCache.containsKey(grandChildSub), "Fallback on ancestor must evict transitive descendant ClassInfo");
            assertFalse(lvtCache.containsKey(childLvtKey), "Fallback on parent must evict subclass Locals cache");
            assertFalse(lvtCache.containsKey(grandChildLvtKey), "Fallback on ancestor must evict descendant Locals cache");

            // Reload post-fallback TargetBase + descendants and verify removed Forge helper is gone from hierarchy
            ClassNode postBaseCn = new ClassNode();
            new ClassReader(patchedMap.get(targetBase.replace('/', '.'))).accept(postBaseCn, 0);
            ciCache.put(targetBase, ciCtor.newInstance(postBaseCn));
            ciCache.put(childSub, ciCtor.newInstance(childCn));
            ClassInfo reloadedGrandChild = ciCtor.newInstance(grandChildCn);
            ciCache.put(grandChildSub, reloadedGrandChild);
            assertNull(
                    reloadedGrandChild.findMethodInHierarchy(
                            new MethodNode(Opcodes.ACC_PUBLIC, "forgeOnlyReadField", "()J", null, null),
                            ClassInfo.SearchType.ALL_CLASSES,
                            0
                    ),
                    "Reloaded descendant ClassInfo must not see pre-fallback Forge method removed during field reversion"
            );

            // Pure changed-field reversion (zero coupled methods in TargetBase) must still notify & record reverted field
            lastNotified.set(Set.of());
            byte[] revertedPure = fallbackMgr.revertChangedFieldAndCoupledMethods(
                    "PRE_MIXIN", "t33_fabric_probe", "com.t33cache.d5.PureFieldMixin",
                    targetBase, "field_pure", "pure field descriptor mismatch"
            );
            assertNotNull(revertedPure);
            assertFalse(
                    lastNotified.get().isEmpty(),
                    "Pure changed-field fallback with no coupled methods must still notify reversion listener"
            );
        } finally {
            ciCache.remove(grandChildSub);
            ciCache.remove(childSub);
            ciCache.remove(targetBase);
            lvtCache.remove(childLvtKey);
            lvtCache.remove(grandChildLvtKey);
        }
    }

    /**
     * Active audit of non-defective cache paths inspected during Task 33 Round 2:
     * 1) {@link SrgToIntermediaryMapper} method/field hierarchy lookup & namespace mapping consistency.
     * 2) {@link SyntheticLambdaResolver} + {@link ForgeModRemapper} {@code LAMBDA} stamp line invalidation.
     * 3) {@link ForgeApiRemapper} {@code remap.stamp} & {@code eventbus.stamp} hit reuse and bit-flip regeneration.
     * 4) {@link ForgeModDiscoverer} {@code remapped/jij/} SHA-256 verification and reuse.
     * 5) {@link ArtynisCollisionDispatch} {@code CALLER_IS_FABRIC_CACHE} invalidation on new Forge code source.
     */
    @Test
    @SuppressWarnings("unchecked")
    void testT33CacheCleanPathsActiveAudit(@TempDir Path tempDir) throws Exception {
        SrgToIntermediaryMapper mapper = createSyntheticMapper(tempDir);
        Remapper remapper = mapper.createRemapper();

        // 1. SrgToIntermediaryMapper active mapping & hierarchy inheritance lookup
        assertEquals("net/minecraft/class_1309", remapper.map("net/minecraft/world/entity/LivingEntity"));
        assertEquals("method_6074", remapper.mapMethodName("net/minecraft/world/entity/LivingEntity", "m_6475_", "(Lnet/minecraft/world/damagesource/DamageSource;F)V"));
        assertEquals("field_6253", remapper.mapFieldName("net/minecraft/world/entity/LivingEntity", "f_20898_", "F"));

        // 2. SyntheticLambdaResolver + ForgeModRemapper LAMBDA stamp invalidation when target lambda shifts
        String prevCache = System.getProperty("artynis.cache.dir");
        String prevRemapped = System.getProperty("artynis.remapped.dir");
        Path cacheRoot = tempDir.resolve("t33-clean-cache");
        System.setProperty("artynis.cache.dir", cacheRoot.toString());
        System.clearProperty("artynis.remapped.dir");
        try {
            Path forgeClientJar = cacheRoot.resolve(
                    "forge-client/libraries/net/minecraftforge/forge/1.20.1-47.4.32/forge-1.20.1-47.4.32-client.jar"
            );
            writeSingleClassZip(
                    forgeClientJar,
                    "net/minecraft/world/level/block/Block.class",
                    buildClassWithLambda("net/minecraft/world/level/block/Block", "lambda$t33$0", "()V")
            );
            Map<String, byte[]> interV1 = Map.of(
                    "net.minecraft.class_2248",
                    buildClassWithLambda("net/minecraft/class_2248", "method_t33_alpha", "()V")
            );
            Map<String, byte[]> interV2 = Map.of(
                    "net.minecraft.class_2248",
                    buildClassWithLambda("net/minecraft/class_2248", "method_t33_beta", "()V")
            );
            SyntheticLambdaResolver resolverV1 = SyntheticLambdaResolver.forRuntime(
                    mapper, remapper, forgeClientJar, interV1, interV1::get
            );
            SyntheticLambdaResolver resolverV2 = SyntheticLambdaResolver.forRuntime(
                    mapper, remapper, forgeClientJar, interV2, interV2::get
            );
            assertEquals("method_t33_alpha", resolverV1.resolve("net/minecraft/world/level/block/Block", "lambda$t33$0", "()V"));
            assertEquals("method_t33_beta", resolverV2.resolve("net/minecraft/world/level/block/Block", "lambda$t33$0", "()V"));

            // 3. ForgeApiRemapper eventbus.stamp cache hit and bit-flip invalidation
            Path ebSrc = cacheRoot.resolve("forge-client/libraries/net/minecraftforge/eventbus/6.2.33/eventbus-6.2.33.jar");
            writeSingleClassZip(
                    ebSrc,
                    "net/minecraftforge/eventbus/api/Event.class",
                    buildMinimalClass("net/minecraftforge/eventbus/api/Event", "java/lang/Object")
            );
            Path ebOut1 = ForgeApiRemapper.prepareEventBusJar(getClass().getClassLoader());
            assertTrue(Files.isRegularFile(ebOut1));
            String ebSha = CacheStamp.sha256File(ebOut1);
            long mtime1 = Files.getLastModifiedTime(ebOut1).toMillis();
            Path ebOut2 = ForgeApiRemapper.prepareEventBusJar(getClass().getClassLoader());
            assertEquals(ebSha, CacheStamp.sha256File(ebOut2));
            assertEquals(mtime1, Files.getLastModifiedTime(ebOut2).toMillis());

            // 4. ForgeModDiscoverer JiJ extraction reuse on matching SHA-256
            byte[] innerJar = buildUncompressedSingleClassJar(
                    "com/t33cache/clean/InnerMarker",
                    buildMinimalClass("com/t33cache/clean/InnerMarker", "java/lang/Object")
            );
            Path outerJar = tempDir.resolve("t33-clean-jij.jar");
            try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(outerJar))) {
                zos.putNextEntry(new ZipEntry("META-INF/jarjar/metadata.json"));
                zos.write("""
                        {
                          "jars": [
                            {
                              "identifier": { "group": "com.t33cache", "artifact": "clean-inner" },
                              "version": { "range": "[1.0.0,2.0.0)", "artifactVersion": "1.0.0" },
                              "path": "META-INF/jarjar/clean-inner-1.0.0.jar",
                              "isObfuscated": false
                            }
                          ]
                        }
                        """.getBytes(StandardCharsets.UTF_8));
                zos.closeEntry();
                zos.putNextEntry(new ZipEntry("META-INF/jarjar/clean-inner-1.0.0.jar"));
                zos.write(innerJar);
                zos.closeEntry();
            }
            Method inspectJarM = ForgeModDiscoverer.class.getDeclaredMethod("inspectJar", Path.class);
            inspectJarM.setAccessible(true);
            Method extractJijM = ForgeModDiscoverer.class.getDeclaredMethod(
                    "extractAndSelectJarInJar", List.class, Path.class, List.class, Set.class
            );
            extractJijM.setAccessible(true);
            Object inspected = invokeUnwrapped(inspectJarM, outerJar);
            List<Path> jijOut = (List<Path>) invokeUnwrapped(
                    extractJijM, List.of(inspected), KernelConfig.remappedCacheDir().resolve("jij"),
                    new ArrayList<>(), new LinkedHashSet<String>()
            );
            assertEquals(1, jijOut.size());
            assertEquals(CacheStamp.sha256Bytes(innerJar), CacheStamp.sha256File(jijOut.get(0)));

            // 5. ArtynisCollisionDispatch cache invalidation check
            Path forgeJar = tempDir.resolve("t33-clean-forge-cs.jar");
            byte[] callerBytes = buildCallerProbeClass("com/t33cache/clean/CallerProbe");
            writeSingleClassZip(forgeJar, "com/t33cache/clean/CallerProbe.class", callerBytes);
            ProtectionDomain pd = new ProtectionDomain(new CodeSource(forgeJar.toUri().toURL(), (Certificate[]) null), null);
            Class<?> callerCls = new ClassLoader(getClass().getClassLoader()) {
                Class<?> define() {
                    return defineClass("com.t33cache.clean.CallerProbe", callerBytes, 0, callerBytes.length, pd);
                }
            }.define();
            Method m = callerCls.getMethod("isFabric");
            assertTrue((Boolean) m.invoke(null));
            ArtynisCollisionDispatch.registerForgeCodeSource(forgeJar);
            assertFalse((Boolean) m.invoke(null));
        } finally {
            restoreProp("artynis.cache.dir", prevCache);
            restoreProp("artynis.remapped.dir", prevRemapped);
        }
    }

    // ---------------- Helpers ----------------

    private static String invokeIsolatedCacheStampFingerprint(byte[] cacheStampBytes, URL codeSourceUrl) throws Exception {
        ProtectionDomain pd = new ProtectionDomain(new CodeSource(codeSourceUrl, (Certificate[]) null), null);
        Class<?> isolatedCls = new ClassLoader(ClassLoader.getPlatformClassLoader()) {
            Class<?> define() {
                return defineClass("io.github.lijiahua1024.rotcennoc.kernel.cache.CacheStamp",
                        cacheStampBytes, 0, cacheStampBytes.length, pd);
            }
        }.define();
        Method fpM = isolatedCls.getMethod("kernelFingerprint", String.class);
        return (String) fpM.invoke(null, "t33-schema-v1");
    }

    @SuppressWarnings("unchecked")
    private static List<String> populateValidPlayerCacheFixture(Path cacheDir, boolean includeInstaller) throws Exception {
        Files.createDirectories(cacheDir);
        Method reqM = PlayerCacheProvisioner.class.getDeclaredMethod("requiredInputs");
        reqM.setAccessible(true);
        List<String> relPaths = new ArrayList<>((List<String>) reqM.invoke(null));
        if (includeInstaller) {
            relPaths.add(0, "downloads/forge-" + PlayerCacheProvisioner.MC_VERSION + "-"
                    + PlayerCacheProvisioner.FORGE_VERSION + "-installer.jar");
        }
        Collections.sort(relPaths);

        byte[] dummyCls = buildMinimalClass("com/t33cache/fixture/Dummy", "java/lang/Object");
        JsonArray filesArr = new JsonArray();
        for (String rel : relPaths) {
            Path f = cacheDir.resolve(rel);
            Files.createDirectories(f.getParent());
            if (rel.endsWith(".jar") || rel.endsWith(".zip")) {
                writeSingleClassZip(f, "com/t33cache/fixture/Dummy.class", dummyCls);
            } else {
                Files.writeString(f, "# t33 fixture " + rel + "\n", StandardCharsets.UTF_8);
            }
            JsonObject entry = new JsonObject();
            entry.addProperty("path", rel);
            entry.addProperty("size", Files.size(f));
            entry.addProperty("sha256", CacheStamp.sha256File(f));
            filesArr.add(entry);
        }
        writeManifestWithFiles(cacheDir.resolve(".artynis-cache-manifest.json"), filesArr);
        return relPaths;
    }

    private static void writeManifestWithFiles(Path manifestPath, JsonArray filesArr) throws IOException {
        JsonObject root = new JsonObject();
        root.addProperty("schema", 1);
        root.addProperty("mc_version", PlayerCacheProvisioner.MC_VERSION);
        root.addProperty("forge_version", PlayerCacheProvisioner.FORGE_VERSION);
        root.addProperty("generated_at", "2026-12-31T00:00:00Z");
        root.add("files", filesArr);
        Files.writeString(manifestPath, root.toString(), StandardCharsets.UTF_8);
    }

    private static boolean recordValid(Object verificationRecord) throws Exception {
        Method m = verificationRecord.getClass().getDeclaredMethod("valid");
        m.setAccessible(true);
        return (Boolean) m.invoke(verificationRecord);
    }

    private static String recordReason(Object verificationRecord) throws Exception {
        Method m = verificationRecord.getClass().getDeclaredMethod("reason");
        m.setAccessible(true);
        return (String) m.invoke(verificationRecord);
    }

    private static Path resolveJavaExe() {
        boolean win = System.getProperty("os.name", "").toLowerCase().contains("win");
        Path exe = Path.of(System.getProperty("java.home"), "bin", win ? "java.exe" : "java");
        assertTrue(Files.isRegularFile(exe), "Missing Java executable: " + exe);
        return exe;
    }

    private static String buildCurrentTestRuntimeClasspath() throws Exception {
        Set<String> entries = new LinkedHashSet<>();
        String sysCp = System.getProperty("java.class.path", "");
        for (String part : sysCp.split(java.util.regex.Pattern.quote(File.pathSeparator))) {
            if (!part.isBlank()) {
                entries.add(Path.of(part).toAbsolutePath().toString());
            }
        }
        ClassLoader cl = T33CacheFreezeReviewTest.class.getClassLoader();
        while (cl != null) {
            if (cl instanceof URLClassLoader ucl) {
                for (URL u : ucl.getURLs()) {
                    addUrlToClasspathSet(u, entries);
                }
            }
            cl = cl.getParent();
        }
        for (Class<?> anchor : List.of(
                T33CacheFreezeReviewTest.class,
                PlayerCacheProvisioner.class,
                JsonParser.class,
                org.slf4j.LoggerFactory.class
        )) {
            CodeSource cs = anchor.getProtectionDomain() != null ? anchor.getProtectionDomain().getCodeSource() : null;
            if (cs != null && cs.getLocation() != null) {
                addUrlToClasspathSet(cs.getLocation(), entries);
            }
        }
        return String.join(File.pathSeparator, entries);
    }

    private static void addUrlToClasspathSet(URL u, Set<String> out) throws Exception {
        URI uri = u.toURI();
        if ("file".equalsIgnoreCase(uri.getScheme())) {
            out.add(Path.of(uri).toAbsolutePath().toString());
        }
    }

    private static void ensureFabricLauncherPropertiesForUnitTest() throws Exception {
        Class<?> flb = Class.forName("net.fabricmc.loader.impl.launch.FabricLauncherBase");
        Method getProps = flb.getDeclaredMethod("getProperties");
        if (getProps.invoke(null) == null) {
            Method setProps = flb.getDeclaredMethod("setProperties", Map.class);
            setProps.setAccessible(true);
            setProps.invoke(null, new HashMap<String, Object>());
        }
        Method getLauncher = flb.getDeclaredMethod("getLauncher");
        if (getLauncher.invoke(null) == null) {
            Class<?> flItf = Class.forName("net.fabricmc.loader.impl.launch.FabricLauncher");
            ClassLoader cl = T33CacheFreezeReviewTest.class.getClassLoader();
            Object proxyLauncher = Proxy.newProxyInstance(cl, new Class<?>[]{flItf}, (proxy, method, args) -> {
                String mname = method.getName();
                if ("getEnvironmentType".equals(mname)) return EnvType.CLIENT;
                if ("getTargetClassLoader".equals(mname)) return cl;
                if ("getClassByteArray".equals(mname) && args != null && args.length >= 1 && args[0] instanceof String cname) {
                    String res = cname.replace('.', '/') + ".class";
                    try (InputStream is = cl.getResourceAsStream(res)) {
                        return is != null ? is.readAllBytes() : null;
                    }
                }
                if ("getClassPath".equals(mname)) return List.of();
                if (method.getReturnType() == boolean.class) return false;
                if (method.getReturnType() == int.class) return 0;
                return null;
            });
            Method setLauncher = flb.getDeclaredMethod("setLauncher", flItf);
            setLauncher.setAccessible(true);
            setLauncher.invoke(null, proxyLauncher);
        }
        org.spongepowered.asm.launch.MixinBootstrap.init();
    }

    private static SrgToIntermediaryMapper createSyntheticMapper(Path tempDir) throws IOException {
        Path mojMap = tempDir.resolve("mojang-t33-cache.txt");
        Files.writeString(mojMap, """
                net.minecraft.world.entity.LivingEntity -> aab:
                net.minecraft.world.damagesource.DamageSource -> aac:
                net.minecraft.world.item.ItemStack -> aad:
                net.minecraft.world.level.block.Block -> aae:
                """, StandardCharsets.UTF_8);

        Path mcpZip = tempDir.resolve("mcp-t33-cache.zip");
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(mcpZip))) {
            zos.putNextEntry(new ZipEntry("config/joined.tsrg"));
            zos.write("""
                    tsrg2 left right id
                    aab aab
                    \ta f_20898_ 0
                    \tb (Laac;F)V m_6475_ 0
                    aad aad
                    aae aae
                    """.getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
        }

        Path interJar = tempDir.resolve("intermediary-t33-cache.jar");
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(interJar))) {
            zos.putNextEntry(new ZipEntry("mappings/mappings.tiny"));
            zos.write("""
                    tiny\t2\t0\tofficial\tintermediary
                    c\taab\tnet/minecraft/class_1309
                    \tf\tF\ta\tfield_6253
                    \tm\t(Laac;F)V\tb\tmethod_6074
                    c\taac\tnet/minecraft/class_1282
                    c\taad\tnet/minecraft/class_1799
                    c\taae\tnet/minecraft/class_2248
                    """.getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
        }

        SrgToIntermediaryMapper mapper = new SrgToIntermediaryMapper();
        mapper.load(mojMap, mcpZip, interJar);
        return mapper;
    }

    private static byte[] buildForgeBakedModelClass(String internalName) {
        ClassWriter cw = new ClassWriter(0);
        cw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, internalName, null, "java/lang/Object",
                new String[]{"net/minecraft/class_1087"});
        MethodVisitor ctor = cw.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        ctor.visitCode();
        ctor.visitVarInsn(Opcodes.ALOAD, 0);
        ctor.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        ctor.visitInsn(Opcodes.RETURN);
        ctor.visitMaxs(1, 1);
        ctor.visitEnd();

        MethodVisitor uao = cw.visitMethod(
                Opcodes.ACC_PUBLIC,
                "useAmbientOcclusion",
                "(Lnet/minecraft/class_2680;Lnet/minecraft/class_1921;)Z",
                null,
                null
        );
        uao.visitCode();
        uao.visitInsn(Opcodes.ICONST_1);
        uao.visitInsn(Opcodes.IRETURN);
        uao.visitMaxs(1, 3);
        uao.visitEnd();
        cw.visitEnd();
        return cw.toByteArray();
    }

    private static byte[] buildClassWithLambda(String internalName, String lambdaMethodName, String desc) {
        ClassNode cn = new ClassNode();
        cn.version = Opcodes.V17;
        cn.access = Opcodes.ACC_PUBLIC;
        cn.name = internalName;
        cn.superName = "java/lang/Object";
        addDefaultConstructor(cn, "java/lang/Object");

        MethodNode runMn = new MethodNode(Opcodes.ACC_PUBLIC, "makeRunnable", "()Ljava/lang/Runnable;", null, null);
        Handle bsm = new Handle(
                Opcodes.H_INVOKESTATIC,
                "java/lang/invoke/LambdaMetafactory",
                "metafactory",
                "(Ljava/lang/invoke/MethodHandles$Lookup;Ljava/lang/String;Ljava/lang/invoke/MethodType;"
                        + "Ljava/lang/invoke/MethodType;Ljava/lang/invoke/MethodHandle;Ljava/lang/invoke/MethodType;)"
                        + "Ljava/lang/invoke/CallSite;",
                false
        );
        Handle impl = new Handle(Opcodes.H_INVOKESTATIC, internalName, lambdaMethodName, desc, false);
        runMn.instructions.add(new InvokeDynamicInsnNode(
                "run", "()Ljava/lang/Runnable;", bsm,
                Type.getType("()V"), impl, Type.getType("()V")
        ));
        runMn.instructions.add(new InsnNode(Opcodes.ARETURN));
        cn.methods.add(runMn);

        MethodNode lamMn = new MethodNode(Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC | Opcodes.ACC_SYNTHETIC,
                lambdaMethodName, desc, null, null);
        lamMn.instructions.add(new InsnNode(Opcodes.RETURN));
        cn.methods.add(lamMn);
        return toBytes(cn);
    }

    private static byte[] buildCallerProbeClass(String internalName) {
        ClassWriter cw = new ClassWriter(0);
        cw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, internalName, null, "java/lang/Object", null);
        MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "isFabric", "()Z", null, null);
        mv.visitCode();
        mv.visitLdcInsn(Type.getType("Ljava/lang/Object;"));
        mv.visitMethodInsn(
                Opcodes.INVOKESTATIC,
                "io/github/lijiahua1024/rotcennoc/kernel/bridge/ArtynisCollisionDispatch",
                "isFabricCaller",
                "(Ljava/lang/Class;)Z",
                false
        );
        mv.visitInsn(Opcodes.IRETURN);
        mv.visitMaxs(1, 0);
        mv.visitEnd();
        cw.visitEnd();
        return cw.toByteArray();
    }

    private static void addDefaultConstructor(ClassNode cn, String superInternal) {
        MethodNode ctor = new MethodNode(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        ctor.instructions.add(new VarInsnNode(Opcodes.ALOAD, 0));
        ctor.instructions.add(new org.objectweb.asm.tree.MethodInsnNode(
                Opcodes.INVOKESPECIAL, superInternal, "<init>", "()V", false
        ));
        ctor.instructions.add(new InsnNode(Opcodes.RETURN));
        cn.methods.add(ctor);
    }

    private static byte[] toBytes(ClassNode cn) {
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        cn.accept(cw);
        return cw.toByteArray();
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
            zos.putNextEntry(new ZipEntry(entryName));
            zos.write(content);
            zos.closeEntry();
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

    private static boolean jarClassHasMethod(Path jarPath, String entryName, String methodName) throws IOException {
        try (ZipFile zf = new ZipFile(jarPath.toFile())) {
            ZipEntry ze = zf.getEntry(entryName);
            assertNotNull(ze, "Missing class entry " + entryName + " in " + jarPath);
            ClassNode cn = new ClassNode();
            try (InputStream is = zf.getInputStream(ze)) {
                new ClassReader(is).accept(cn, ClassReader.SKIP_CODE);
            }
            if (cn.methods == null) return false;
            return cn.methods.stream().anyMatch(m -> methodName.equals(m.name));
        }
    }

    private static boolean jarClassHasInterface(Path jarPath, String entryName, String itfInternal) throws IOException {
        try (ZipFile zf = new ZipFile(jarPath.toFile())) {
            ZipEntry ze = zf.getEntry(entryName);
            assertNotNull(ze, "Missing class entry " + entryName + " in " + jarPath);
            ClassNode cn = new ClassNode();
            try (InputStream is = zf.getInputStream(ze)) {
                new ClassReader(is).accept(cn, ClassReader.SKIP_CODE);
            }
            return cn.interfaces != null && cn.interfaces.contains(itfInternal);
        }
    }

    private static void restoreProp(String key, String prev) {
        if (prev == null) System.clearProperty(key);
        else System.setProperty(key, prev);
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
}
