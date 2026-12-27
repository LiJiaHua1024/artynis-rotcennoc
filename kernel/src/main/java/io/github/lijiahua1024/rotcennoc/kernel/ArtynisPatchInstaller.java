package io.github.lijiahua1024.rotcennoc.kernel;

import io.github.lijiahua1024.rotcennoc.kernel.fml.ArtynisFmlBootstrap;
import io.github.lijiahua1024.rotcennoc.kernel.patch.PatchEngine;
import io.github.lijiahua1024.rotcennoc.kernel.patch.PatchManifest;
import io.github.lijiahua1024.rotcennoc.kernel.patch.SafeClassWriter;
import io.github.lijiahua1024.rotcennoc.kernel.remap.ForgeApiRemapper;
import io.github.lijiahua1024.rotcennoc.kernel.remap.SrgToIntermediaryMapper;
import io.github.lijiahua1024.rotcennoc.kernel.verify.BytecodeVerifier;
import io.github.lijiahua1024.rotcennoc.kernel.verify.CrossClassReferenceVerifier;
import net.fabricmc.api.EnvType;
import net.fabricmc.loader.impl.FabricLoaderImpl;
import net.fabricmc.loader.impl.game.patch.GameTransformer;
import net.fabricmc.loader.impl.launch.FabricLauncher;
import net.fabricmc.loader.impl.launch.FabricLauncherBase;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.commons.Remapper;
import org.objectweb.asm.tree.ClassNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.asm.mixin.Mixins;
import org.spongepowered.asm.mixin.transformer.ClassInfo;

import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

/**
 * Installs transformed EventBus + Forge runtime libs + remapped Forge API and manifest/D17-driven
 * GameTransformer patches once, invoked during MixinProcessor.selectConfigs() BEFORE prepareConfigs()
 * builds Mixin ClassInfo metadata for any target class.
 */
public final class ArtynisPatchInstaller {
    private static final Logger LOGGER = LoggerFactory.getLogger("artynis-installer");

    private static volatile boolean installed = false;
    private static PatchEngine installedEngine;
    private static SrgToIntermediaryMapper installedMapper;
    private static Map<String, byte[]> installedPatchedClasses;
    private static Path installedRemappedForgeUniversal;
    private static Path installedRemappedAddedMc;

    private ArtynisPatchInstaller() {}

    @SuppressWarnings("unchecked")
    public static synchronized void installOnce(String trigger) {
        if (installed) return;
        if (!KernelConfig.isEnabled()) {
            LOGGER.info("Artynis Rotcennoc disabled via -Dartynis.enabled=false (trigger={})", trigger);
            installed = true;
            return;
        }
        long t0 = System.currentTimeMillis();
        try {
            Mixins.registerErrorHandlerClass(ArtynisMixinErrorHandler.class.getName());

            PatchManifest manifest = PatchManifest.load(
                    KernelConfig.manifestPathOverride(),
                    KernelConfig.conflictsPathOverride()
            );

            SrgToIntermediaryMapper mapper = new SrgToIntermediaryMapper();
            mapper.load(
                    KernelConfig.mojangMappingsPath(),
                    KernelConfig.mcpConfigZipPath(),
                    KernelConfig.intermediaryJarPath(),
                    KernelConfig.vanillaSrgClientJar(),
                    KernelConfig.vanillaSrgServerJar(),
                    KernelConfig.forgeClientJar(),
                    KernelConfig.forgeUniversalJar()
            );
            Remapper remapper = mapper.createRemapper();

            FabricLauncher launcher = FabricLauncherBase.getLauncher();

            // 1. Add EventBus (with EventSubclassTransformer on Event) + Forge base runtime libs FIRST
            //    so Forge's own CoreMod / ASMAPI / RuntimeEnumExtender / CapabilityTokenSubclass /
            //    ObjectHolderDefinalize / EventAccessTransformer classes are on KnotClassLoader.
            Path transformedEventBus = ForgeApiRemapper.prepareEventBusJar(launcher.getTargetClassLoader());
            launcher.addToClassPath(transformedEventBus);
            List<Path> baseLibs = ForgeApiRemapper.collectBaseRuntimeLibs();
            for (Path lib : baseLibs) {
                launcher.addToClassPath(lib);
            }

            // 2. Remap & D17-transform Forge universal jar + 8 Forge-added MC classes and inject onto classpath
            ForgeApiRemapper.PreparedClasspath prepared = ForgeApiRemapper.prepare(
                    mapper, remapper, manifest, launcher.getTargetClassLoader());
            launcher.addToClassPath(prepared.remappedForgeUniversal());
            launcher.addToClassPath(prepared.remappedAddedMcClasses());
            if (launcher.getEnvironmentType() == EnvType.SERVER && prepared.remappedServerExtraMcClasses() != null) {
                launcher.addToClassPath(prepared.remappedServerExtraMcClasses());
            }
            LOGGER.info("[{}] Added transformed EventBus, {} Forge runtime libs, remapped Forge API, and added MC classes to classpath",
                    trigger, baseLibs.size());

            // 3. Build PatchEngine (loads Forge JS coremods + FML launch plugins) and transform target vanilla classes
            PatchEngine engine = new PatchEngine(manifest, mapper, remapper);
            GameTransformer transformer = FabricLoaderImpl.INSTANCE.getGameProvider().getEntrypointTransformer();
            Field patchedField = GameTransformer.class.getDeclaredField("patchedClasses");
            patchedField.setAccessible(true);
            Map<String, byte[]> existing = (Map<String, byte[]>) patchedField.get(transformer);
            Map<String, byte[]> merged = existing != null ? new HashMap<>(existing) : new HashMap<>();
            LOGGER.info("[{}] Fabric Loader pre-existing GameTransformer.patchedClasses ({}): {}",
                    trigger, merged.size(), new TreeSet<>(merged.keySet()));

            SafeClassWriter.ClassByteSource byteSource = internalName -> {
                String dot = internalName.replace('/', '.');
                byte[] b = merged.get(dot);
                if (b != null) return b;
                try {
                    byte[] fromLauncher = launcher.getClassByteArray(dot, false);
                    if (fromLauncher != null) return fromLauncher;
                } catch (IOException ignored) {}
                return SafeClassWriter.fromMapAndClassLoader(null, launcher.getTargetClassLoader()).findClassBytes(internalName);
            };

            int transformed = 0;
            int recomputedFrames = 0;
            int skippedMissingOnSide = 0;
            Set<String> transformedInternal = new HashSet<>();
            for (String interInternal : engine.targetInternalClasses()) {
                String dotName = interInternal.replace('/', '.');
                byte[] baseBytes = merged.get(dotName);
                if (baseBytes == null) {
                    baseBytes = launcher.getClassByteArray(dotName, false);
                }
                if (baseBytes == null) {
                    skippedMissingOnSide++;
                    continue;
                }
                ClassNode cn = new ClassNode();
                new ClassReader(baseBytes).accept(cn, 0);
                PatchEngine.TransformResult res = engine.transformClassNode(cn);
                if (res.changed()) {
                    ClassWriter cw = res.needsComputeFrames()
                            ? new SafeClassWriter(ClassWriter.COMPUTE_FRAMES, byteSource)
                            : new ClassWriter(0);
                    cn.accept(cw);
                    merged.put(dotName, cw.toByteArray());
                    transformedInternal.add(interInternal);
                    transformed++;
                    if (res.needsComputeFrames()) recomputedFrames++;
                }
            }
            patchedField.set(transformer, merged);

            int evicted = evictStaleClassInfo(transformedInternal);
            installedEngine = engine;
            installedMapper = mapper;
            installedPatchedClasses = merged;
            installedRemappedForgeUniversal = prepared.remappedForgeUniversal();
            installedRemappedAddedMc = prepared.remappedAddedMcClasses();
            installed = true;

            LOGGER.info("[{}] Installed pre-Mixin Forge+D17 patches on {} classes ({} COMPUTE_FRAMES, {} absent on this side, {} stale ClassInfo evicted) in {}ms",
                    trigger, transformed, recomputedFrames, skippedMissingOnSide, evicted, System.currentTimeMillis() - t0);

            runOptionalPreMixinDump(launcher, mapper, manifest, merged, prepared.remappedAddedMcClasses());
        } catch (Throwable t) {
            throw new RuntimeException("ArtynisPatchInstaller failed (trigger=" + trigger + ")", t);
        }
    }

    private static void runOptionalPreMixinDump(
            FabricLauncher launcher, SrgToIntermediaryMapper mapper, PatchManifest manifest,
            Map<String, byte[]> merged, Path addedMcJar
    ) throws IOException {
        String outPath = KernelConfig.preMixinDumpOutput();
        if (outPath == null || outPath.isBlank()) return;

        long t0 = System.currentTimeMillis();
        Map<String, byte[]> addedMcBytes = new HashMap<>();
        if (addedMcJar != null && Files.exists(addedMcJar)) {
            try (ZipFile zf = new ZipFile(addedMcJar.toFile())) {
                Enumeration<? extends ZipEntry> en = zf.entries();
                while (en.hasMoreElements()) {
                    ZipEntry ze = en.nextElement();
                    if (!ze.getName().endsWith(".class")) continue;
                    String internal = ze.getName().substring(0, ze.getName().length() - 6);
                    try (var is = zf.getInputStream(ze)) {
                        addedMcBytes.put(internal, is.readAllBytes());
                    }
                }
            }
        }
        TreeSet<String> candidateInter = new TreeSet<>();
        for (String dot : merged.keySet()) {
            String internal = dot.replace('.', '/');
            if (isVanillaPrefix(internal)) candidateInter.add(internal);
        }
        for (PatchManifest.AddedClassEntry ac : manifest.addedClasses()) {
            if (isVanillaPrefix(ac.inter())) candidateInter.add(ac.inter());
        }
        // Enumerate all vanilla SRG classes from client/server SRG jars mapped to Intermediary
        Path[] srgJars = new Path[]{KernelConfig.vanillaSrgClientJar(), KernelConfig.vanillaSrgServerJar()};
        for (Path jar : srgJars) {
            if (jar == null || !Files.exists(jar)) continue;
            try (ZipFile zf = new ZipFile(jar.toFile())) {
                Enumeration<? extends ZipEntry> en = zf.entries();
                while (en.hasMoreElements()) {
                    ZipEntry ze = en.nextElement();
                    String name = ze.getName();
                    if (!name.endsWith(".class")) continue;
                    String moj = name.substring(0, name.length() - 6);
                    if (!isVanillaPrefix(moj)) continue;
                    String inter = mapper.mapClass(moj);
                    if (isVanillaPrefix(inter)) candidateInter.add(inter);
                }
            }
        }

        Path zipOut = Path.of(outPath).toAbsolutePath();
        Files.createDirectories(zipOut.getParent());
        int dumped = 0;
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(zipOut))) {
            for (String inter : candidateInter) {
                String dot = inter.replace('/', '.');
                byte[] bytes = merged.get(dot);
                if (bytes == null) {
                    bytes = addedMcBytes.get(inter);
                }
                if (bytes == null) {
                    bytes = launcher.getClassByteArray(dot, false);
                }
                if (bytes == null) continue;
                zos.putNextEntry(new ZipEntry(inter + ".class"));
                zos.write(bytes);
                zos.closeEntry();
                dumped++;
            }
        }
        LOGGER.info("Dumped {} pre-Mixin vanilla/added MC classes in {}ms -> {}", dumped, System.currentTimeMillis() - t0, zipOut);
        if (KernelConfig.exitAfterPreMixinDump()) {
            System.exit(0);
        }
    }

    public static void runOptionalCrossRefVerification() {
        String outPath = KernelConfig.crossRefVerifyOutput();
        if (outPath == null || outPath.isBlank()) return;
        if (installedEngine == null || installedPatchedClasses == null) {
            throw new IllegalStateException("PatchEngine not installed before CrossClassReferenceVerifier");
        }
        try {
            Path jsonOut = Path.of(outPath).toAbsolutePath();
            String fname = jsonOut.getFileName().toString();
            String txtName = fname.endsWith(".json") ? fname.substring(0, fname.length() - 5) + ".txt" : fname + ".txt";
            Path txtOut = jsonOut.resolveSibling(txtName);
            CrossClassReferenceVerifier.verify(
                    installedEngine,
                    installedPatchedClasses,
                    FabricLauncherBase.getLauncher(),
                    installedRemappedForgeUniversal,
                    installedRemappedAddedMc,
                    jsonOut,
                    txtOut
            );
            if (KernelConfig.exitAfterCrossRefVerify()) {
                System.exit(0);
            }
        } catch (RuntimeException re) {
            throw re;
        } catch (Throwable t) {
            throw new RuntimeException("CrossClassReferenceVerifier failed", t);
        }
    }

    private static boolean isVanillaPrefix(String internal) {
        return internal.startsWith("net/minecraft/") || internal.startsWith("com/mojang/");
    }

    @SuppressWarnings("unchecked")
    private static int evictStaleClassInfo(Set<String> transformedInternal) {
        try {
            Field cacheField = ClassInfo.class.getDeclaredField("cache");
            cacheField.setAccessible(true);
            Map<String, ClassInfo> cache = (Map<String, ClassInfo>) cacheField.get(null);
            if (cache == null) return 0;
            int removed = 0;
            for (String internal : transformedInternal) {
                if (cache.remove(internal) != null) removed++;
            }
            return removed;
        } catch (Throwable t) {
            LOGGER.warn("Could not inspect ClassInfo.cache for stale entries: {}", t.toString());
            return 0;
        }
    }

    public static void initializeFml() {
        if (!KernelConfig.isEnabled()) return;
        if (installedMapper == null || installedRemappedForgeUniversal == null) {
            throw new IllegalStateException("PatchEngine not installed before FML bootstrap");
        }
        ArtynisFmlBootstrap.initialize(installedMapper, installedRemappedForgeUniversal);
    }

    public static void runOptionalBytecodeVerification() {
        String verifyOut = KernelConfig.bytecodeVerifyOutput();
        if (verifyOut == null || verifyOut.isBlank()) return;
        if (installedEngine == null || installedPatchedClasses == null) {
            throw new IllegalStateException("PatchEngine not installed before BytecodeVerifier");
        }
        try {
            BytecodeVerifier.VerifyReport report = BytecodeVerifier.verify(
                    installedEngine,
                    installedPatchedClasses,
                    FabricLauncherBase.getLauncher().getTargetClassLoader(),
                    Path.of(verifyOut)
            );
            if (KernelConfig.exitAfterBytecodeVerify()) {
                System.exit(report.passed() ? 0 : 2);
            }
            if (!report.passed()) {
                throw new IllegalStateException("BytecodeVerifier failed: insnMismatches="
                        + report.instructionMismatches().size()
                        + ", asmErrors=" + report.asmVerifyErrors().size()
                        + ", fieldErrors=" + report.fieldRefErrors().size());
            }
        } catch (RuntimeException re) {
            throw re;
        } catch (Throwable t) {
            throw new RuntimeException("BytecodeVerifier failed", t);
        }
    }
}
