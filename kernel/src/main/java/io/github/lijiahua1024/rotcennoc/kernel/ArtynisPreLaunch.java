package io.github.lijiahua1024.rotcennoc.kernel;

import io.github.lijiahua1024.rotcennoc.kernel.patch.PatchEngine;
import io.github.lijiahua1024.rotcennoc.kernel.patch.PatchManifest;
import io.github.lijiahua1024.rotcennoc.kernel.remap.ForgeApiRemapper;
import io.github.lijiahua1024.rotcennoc.kernel.remap.SrgToIntermediaryMapper;
import io.github.lijiahua1024.rotcennoc.kernel.verify.BytecodeVerifier;
import net.fabricmc.loader.api.entrypoint.PreLaunchEntrypoint;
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

import java.lang.reflect.Field;
import java.nio.file.Path;
import java.util.*;

/**
 * PreLaunch entrypoint that:
 *   1. Remaps the real Forge 47.4.32 universal jar and Forge-added MC classes to Intermediary and adds them + Forge runtime libs to KnotClassLoader.
 *   2. Registers ArtynisMixinErrorHandler so any out-of-list Mixin failure clearly logs mod + target method (D8).
 *   3. Injects all manifest-driven Forge patches into Fabric Loader's GameTransformer BEFORE Mixin reads ClassInfo or applies any mixins (D8).
 *   4. Optionally runs BytecodeVerifier (Criterion 2) immediately after installing pre-Mixin bytecode.
 */
public final class ArtynisPreLaunch implements PreLaunchEntrypoint {
    private static final Logger LOGGER = LoggerFactory.getLogger("artynis-prelaunch");

    @Override
    @SuppressWarnings("unchecked")
    public void onPreLaunch() {
        if (!KernelConfig.isEnabled()) {
            LOGGER.info("Artynis Rotcennoc disabled via -Dartynis.enabled=false");
            return;
        }
        long t0 = System.currentTimeMillis();
        try {
            // 1. Register Mixin error handler (D8)
            Mixins.registerErrorHandlerClass(ArtynisMixinErrorHandler.class.getName());

            // 2. Load manifest & conflicts
            PatchManifest manifest = PatchManifest.load(
                    KernelConfig.manifestPathOverride(),
                    KernelConfig.conflictsPathOverride()
            );

            // 3. Load SRG -> Intermediary mappings with full vanilla + Forge + universal hierarchy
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

            // 4. Prepare remapped real Forge API jar + added MC classes + Forge runtime libs on KnotClassLoader classpath
            ForgeApiRemapper.PreparedClasspath prepared = ForgeApiRemapper.prepare(mapper, remapper, manifest);
            FabricLauncher launcher = FabricLauncherBase.getLauncher();
            launcher.addToClassPath(prepared.remappedForgeUniversal());
            launcher.addToClassPath(prepared.remappedAddedMcClasses());
            for (Path lib : prepared.runtimeLibs()) {
                launcher.addToClassPath(lib);
            }
            LOGGER.info("Added remapped Forge API, added MC classes, and {} Forge runtime libs to classpath",
                    prepared.runtimeLibs().size());

            // 5. Initialize PatchEngine and install pre-Mixin patches into Fabric Loader's GameTransformer
            PatchEngine engine = new PatchEngine(manifest, mapper, remapper);
            GameTransformer transformer = FabricLoaderImpl.INSTANCE.getGameProvider().getEntrypointTransformer();
            Field patchedField = GameTransformer.class.getDeclaredField("patchedClasses");
            patchedField.setAccessible(true);
            Map<String, byte[]> existing = (Map<String, byte[]>) patchedField.get(transformer);
            Map<String, byte[]> merged = existing != null ? new HashMap<>(existing) : new HashMap<>();
            LOGGER.info("Fabric Loader pre-existing GameTransformer.patchedClasses ({}): {}",
                    merged.size(), new TreeSet<>(merged.keySet()));

            int transformed = 0;
            int skippedMissingOnSide = 0;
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
                    transformed++;
                }
            }
            patchedField.set(transformer, merged);
            LOGGER.info("Installed pre-Mixin Forge patches on {} classes ({} absent on this side) in {}ms",
                    transformed, skippedMissingOnSide, System.currentTimeMillis() - t0);

            // 6. Optional Criterion 2 pre-Mixin bytecode verification
            String verifyOut = KernelConfig.bytecodeVerifyOutput();
            if (verifyOut != null && !verifyOut.isBlank()) {
                BytecodeVerifier.VerifyReport report = BytecodeVerifier.verify(
                        engine, merged, launcher.getTargetClassLoader(), Path.of(verifyOut)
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
            }
        } catch (Throwable t) {
            throw new RuntimeException("ArtynisPreLaunch failed to install Forge patch engine", t);
        }
    }
}
