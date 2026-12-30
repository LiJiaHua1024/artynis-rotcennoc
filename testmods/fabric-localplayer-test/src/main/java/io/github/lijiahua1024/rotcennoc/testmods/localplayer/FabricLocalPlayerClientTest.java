package io.github.lijiahua1024.rotcennoc.testmods.localplayer;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

public final class FabricLocalPlayerClientTest implements ClientModInitializer {
    private static final Logger LOGGER = LoggerFactory.getLogger("artynis_fabric_localplayer_client");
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
            LOGGER.error("[LOCALPLAYER-FABRIC-CLIENT] failed", t);
            writeReport(outProp, errorReport(t));
            finished = true;
            mc.stop();
        }
    }

    private void tick(Minecraft mc, String outProp) {
        if (mc.player == null || mc.level == null) {
            if (!launchRequested && mc.getOverlay() == null && mc.screen instanceof TitleScreen) {
                titleTicks++;
                if (titleTicks >= 5) {
                    launchRequested = true;
                    ProbeWorld.launchFlatWorld(mc, "localplayer-client-fabric", 1317L);
                }
            }
            return;
        }
        if (state == 0) {
            waitTicks++;
            if (waitTicks < 5) {
                return;
            }
            state = 1;
            LocalPlayerProbeState.reset();
            for (int i = 0; i < 3; i++) {
                mc.player.aiStep();
            }
            JsonObject root = new JsonObject();
            root.addProperty("probe_hits", LocalPlayerProbeState.hits);
            root.addProperty("ok", LocalPlayerProbeState.hits > 0);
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
            LOGGER.info("[LOCALPLAYER-FABRIC-CLIENT] wrote report -> {}", outPath);
        } catch (Throwable t) {
            throw new RuntimeException("failed to write localplayer client report", t);
        }
    }
}
