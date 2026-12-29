package io.github.lijiahua1024.rotcennoc.testmods.blocks;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.block.Blocks;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

public final class FabricBlocksTestMod implements ModInitializer {
    public static final String MOD_ID = "artynis_fabric_blocks";
    private static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);
    private static final int PROBE_TICK = 20;

    private int ticks;
    private boolean done;

    @Override
    public void onInitialize() {
        String outProp = System.getProperty("artynis.t23.out");
        if (outProp == null || outProp.isBlank()) {
            return;
        }
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (done) {
                return;
            }
            ticks++;
            if (ticks < PROBE_TICK) {
                return;
            }
            done = true;
            runProbe(server, outProp);
        });
    }

    private void runProbe(MinecraftServer server, String outProp) {
        JsonObject root = new JsonObject();
        try {
            Object air = Blocks.AIR;
            int redirectCalls = BlocksProbeState.redirectCalls;
            int modifyBefore = BlocksProbeState.modifyArgCalls;
            Blocks.rebuildCache();
            int rebuildDelta = BlocksProbeState.modifyArgCalls - modifyBefore;
            root.addProperty("redirect_calls", redirectCalls);
            root.addProperty("rebuild_calls", rebuildDelta);
            root.addProperty("air_present", air != null);
            boolean ok = redirectCalls > 0 && rebuildDelta == 1;
            root.addProperty("ok", ok);
            write(outProp, root);
            LOGGER.info("[BLOCKS-FABRIC] Wrote report -> {}", outProp);
        } catch (Throwable t) {
            LOGGER.error("[BLOCKS-FABRIC] Failed executing Fabric blocks test", t);
            writeError(outProp, t);
        } finally {
            if ("true".equalsIgnoreCase(System.getProperty("artynis.t23.halt", "true"))) {
                server.halt(false);
            }
        }
    }

    private static void write(String outProp, JsonObject root) throws Exception {
        Path outPath = Path.of(outProp);
        if (outPath.getParent() != null) {
            Files.createDirectories(outPath.getParent());
        }
        Files.writeString(outPath,
                new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create().toJson(root),
                StandardCharsets.UTF_8);
    }

    private static void writeError(String outProp, Throwable t) {
        try {
            JsonObject err = new JsonObject();
            err.addProperty("error", t.getClass().getName() + ": " + t.getMessage());
            Path outPath = Path.of(outProp);
            if (outPath.getParent() != null) {
                Files.createDirectories(outPath.getParent());
            }
            Files.writeString(outPath, err.toString(), StandardCharsets.UTF_8);
        } catch (Throwable ignored) {
        }
    }
}
