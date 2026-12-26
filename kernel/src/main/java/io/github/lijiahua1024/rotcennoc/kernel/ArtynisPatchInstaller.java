package io.github.lijiahua1024.rotcennoc.kernel;

import io.github.lijiahua1024.rotcennoc.kernel.patch.PatchEngine;
import io.github.lijiahua1024.rotcennoc.kernel.patch.PatchManifest;
import io.github.lijiahua1024.rotcennoc.kernel.remap.ForgeApiRemapper;
import io.github.lijiahua1024.rotcennoc.kernel.remap.SrgToIntermediaryMapper;
import io.github.lijiahua1024.rotcennoc.kernel.verify.BytecodeVerifier;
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

import java.lang.reflect.Field;
import java.nio.file.Path;
import java.util.*;

/**
 * Installs remapped Forge API + runtime libraries and manifest-driven GameTransformer patches once,
 * invoked during MixinProcessor.selectConfigs() (via ArtynisEarlyPlugin.onLoad) BEFORE prepareConfigs()
 * builds Mixin ClassInfo metadata for any target class.
 */
public final class ArtynisPatchInstaller {
    private static final Logger LOGGER = LoggerFactory.getLogger("artynis-installer");

    private static volatile boolean installed = false;
    private static PatchEngine installedEngine;
    private static Map<String, byte[]> installedPatchedClasses;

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

            ForgeApiRemapper.PreparedClasspath prepared = ForgeApiRemapper.prepare(mapper, remapper, manifest);
            FabricLauncher launcher = FabricLauncherBase.getLauncher();
            launcher.addToClassPath(prepared.remappedForgeUniversal());
            launcher.addToClassPath(prepared.remappedAddedMcClasses());
            for (Path lib : prepared.runtimeLibs()) {
                launcher.addToClassPath(lib);
            }
            LOGGER.info("[{}] Added remapped Forge API, added MC classes, and {} Forge runtime libs to classpath",
                    trigger, prepared.runtimeLibs().size());

            PatchEngine engine = new PatchEngine(manifest, mapper, remapper);
            GameTransformer transformer = FabricLoaderImpl.INSTANCE.getGameProvider().getEntrypointTransformer();
            Field patchedField = GameTransformer.class.getDeclaredField("patchedClasses");
            patchedField.setAccessible(true);
            Map<String, byte[]> existing = (Map<String, byte[]>) patchedField.get(transformer);
            Map<String, byte[]> merged = existing != null ? new HashMap<>(existing) : new HashMap<>();
            LOGGER.info("[{}] Fabric Loader pre-existing GameTransformer.patchedClasses ({}): {}",
                    trigger, merged.size(), new TreeSet<>(merged.keySet()));

            int transformed = 0;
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
                if (engine.transformClassNode(cn)) {
                    ClassWriter cw = new ClassWriter(0);
                    cn.accept(cw);
                    merged.put(dotName, cw.toByteArray());
                    transformedInternal.add(interInternal);
                    transformed++;
                }
            }
            patchedField.set(transformer, merged);

            // Evict any target class entries that might have entered ClassInfo.cache before our plugin ran
            int evicted = evictStaleClassInfo(transformedInternal);
            installedEngine = engine;
            installedPatchedClasses = merged;
            installed = true;

            LOGGER.info("[{}] Installed pre-Mixin Forge patches on {} classes ({} absent on this side, {} stale ClassInfo evicted) in {}ms",
                    trigger, transformed, skippedMissingOnSide, evicted, System.currentTimeMillis() - t0);
        } catch (Throwable t) {
            throw new RuntimeException("ArtynisPatchInstaller failed (trigger=" + trigger + ")", t);
        }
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
