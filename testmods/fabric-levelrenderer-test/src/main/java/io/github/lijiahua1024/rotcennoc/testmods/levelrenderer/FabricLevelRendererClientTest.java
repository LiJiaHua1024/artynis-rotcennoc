package io.github.lijiahua1024.rotcennoc.testmods.levelrenderer;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

public final class FabricLevelRendererClientTest implements ClientModInitializer {
    private static final Logger LOGGER = LoggerFactory.getLogger("artynis_fabric_levelrenderer_client");
    private int titleTicks;
    private int state;
    private int waitTicks;
    private boolean launchRequested;
    private boolean finished;

    @Override
    public void onInitializeClient() {
        String outProp = System.getProperty("artynis.t23.out");
        if (outProp == null || outProp.isBlank()) {
            return;
        }
        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            if (!finished) {
                tickSafely(mc, outProp);
            }
        });
    }

    private void tickSafely(Minecraft mc, String outProp) {
        try {
            tick(mc, outProp);
        } catch (Throwable t) {
            LOGGER.error("[LEVELRENDERER-FABRIC-CLIENT] failed", t);
            writeReport(outProp, errorReport(t));
            finished = true;
            mc.stop();
        }
    }

    private void tick(Minecraft mc, String outProp) throws Exception {
        if (mc.player == null || mc.level == null) {
            if (!launchRequested && mc.getOverlay() == null && mc.screen instanceof TitleScreen) {
                titleTicks++;
                if (titleTicks >= 5) {
                    launchRequested = true;
                    ProbeWorld.launchFlatWorld(mc, "levelrenderer-client-fabric", 1318L);
                }
            }
            return;
        }
        if (state == 0) {
            waitTicks++;
            if (waitTicks < 10) {
                return;
            }
            state = 1;
            Method method = null;
            for (Method m : LevelRenderer.class.getDeclaredMethods()) {
                Class<?>[] p = m.getParameterTypes();
                if (Modifier.isStatic(m.getModifiers()) && m.getReturnType() == int.class
                        && p.length == 3 && p[0] == BlockAndTintGetter.class
                        && p[1] == BlockState.class && p[2] == BlockPos.class) {
                    method = m;
                    break;
                }
            }
            if (method == null) {
                throw new IllegalStateException("LevelRenderer.getLightColor not found");
            }
            method.setAccessible(true);
            BlockPos pos = new BlockPos(8, -63, 8);
            BlockState blockState = Blocks.GLOWSTONE.defaultBlockState();
            LevelRendererProbeState.reset();
            int result = 0;
            for (int i = 0; i < 2; i++) {
                result = (int) method.invoke(null, mc.level, blockState, pos);
            }
            JsonObject root = new JsonObject();
            root.addProperty("probe_hits", LevelRendererProbeState.hits);
            root.addProperty("light_result", result);
            root.addProperty("ok", LevelRendererProbeState.hits > 0);
            writeReport(outProp, root);
            finished = true;
            mc.stop();
        }
    }

    private static JsonObject errorReport(Throwable t) {
        JsonObject root = new JsonObject();
        root.addProperty("error", t.getClass().getName() + ": " + t.getMessage());
        return root;
    }

    private static void writeReport(String outProp, JsonObject root) {
        try {
            Path outPath = Path.of(outProp);
            if (outPath.getParent() != null) {
                Files.createDirectories(outPath.getParent());
            }
            Files.writeString(outPath,
                    new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create().toJson(root),
                    StandardCharsets.UTF_8);
            LOGGER.info("[LEVELRENDERER-FABRIC-CLIENT] wrote report -> {}", outPath);
        } catch (Throwable t) {
            throw new RuntimeException("failed to write levelrenderer client report", t);
        }
    }
}
