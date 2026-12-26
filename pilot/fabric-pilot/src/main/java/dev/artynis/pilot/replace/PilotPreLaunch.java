package dev.artynis.pilot.replace;

import dev.artynis.pilot.probe.PilotModeConfig;
import net.fabricmc.loader.api.entrypoint.PreLaunchEntrypoint;
import net.fabricmc.loader.impl.FabricLoaderImpl;
import net.fabricmc.loader.impl.game.patch.GameTransformer;
import net.fabricmc.loader.impl.launch.FabricLauncherBase;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.tree.ClassNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.reflect.Field;
import java.util.HashMap;
import java.util.Map;

/**
 * Candidate Replace Hook #2: Injects Forge-replaced class bytecode into Fabric Loader's
 * GameTransformer BEFORE Mixin reads ClassInfo or applies any mixins.
 */
public class PilotPreLaunch implements PreLaunchEntrypoint {
    private static final Logger LOGGER = LoggerFactory.getLogger("pilot-prelaunch");

    @Override
    @SuppressWarnings("unchecked")
    public void onPreLaunch() {
        LOGGER.info("PilotPreLaunch starting: mode={}, hook={}, samples={}",
                PilotModeConfig.mode(), PilotModeConfig.replaceHook(), PilotModeConfig.enabledSamples());
        if (!PilotModeConfig.useGameTransformerHook()) {
            return;
        }
        try {
            ForgePatchEngine engine = ForgePatchEngine.get();
            GameTransformer transformer = FabricLoaderImpl.INSTANCE.getGameProvider().getEntrypointTransformer();
            Field patchedField = GameTransformer.class.getDeclaredField("patchedClasses");
            patchedField.setAccessible(true);
            Map<String, byte[]> existing = (Map<String, byte[]>) patchedField.get(transformer);
            Map<String, byte[]> merged = existing != null ? new HashMap<>(existing) : new HashMap<>();

            for (String internalName : engine.targetInternalClasses()) {
                String dotName = internalName.replace('/', '.');
                byte[] baseBytes = merged.get(dotName);
                if (baseBytes == null) {
                    baseBytes = FabricLauncherBase.getLauncher().getClassByteArray(dotName, false);
                }
                if (baseBytes == null) {
                    // e.g. client-only ChatScreen on dedicated server
                    LOGGER.info("[GameTransformer] Class not present on this side, skipping: {}", dotName);
                    continue;
                }
                ClassNode cn = new ClassNode();
                new ClassReader(baseBytes).accept(cn, 0);
                if (engine.transformClassNode(cn)) {
                    // Preserve Forge's compiled StackMapTables without triggering early classloading
                    ClassWriter cw = new ClassWriter(0);
                    cn.accept(cw);
                    merged.put(dotName, cw.toByteArray());
                    LOGGER.info("[GameTransformer] Installed pre-Mixin replacement for {}", dotName);
                }
            }
            patchedField.set(transformer, merged);
        } catch (Throwable t) {
            throw new RuntimeException("Failed to install GameTransformer pre-Mixin replacements", t);
        }
    }
}
