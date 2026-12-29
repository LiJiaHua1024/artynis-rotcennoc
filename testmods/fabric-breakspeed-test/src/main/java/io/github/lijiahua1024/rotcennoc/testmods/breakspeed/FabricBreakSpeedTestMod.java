package io.github.lijiahua1024.rotcennoc.testmods.breakspeed;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.mojang.authlib.GameProfile;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

/**
 * Fabric-side test mod for the Task 23 player_speed conflict group.
 * Its mixin mimics puzzles-lib's @ModifyVariable(method="getDestroySpeed", at=@At("LOAD"),
 * slice from Player.onGround) handler; removing it must change the recorded probe results.
 */
public final class FabricBreakSpeedTestMod implements ModInitializer {
    public static final String MOD_ID = "artynis_fabric_breakspeed";
    private static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    @Override
    public void onInitialize() {
        ServerLifecycleEvents.SERVER_STARTED.register(this::onServerStarted);
    }

    private void onServerStarted(MinecraftServer server) {
        String outProp = System.getProperty("artynis.t23.out");
        if (outProp == null || outProp.isBlank()) {
            return;
        }
        JsonObject root = new JsonObject();
        try {
            ServerLevel level = server.overworld();
            ServerPlayer player = new ServerPlayer(server, level,
                    new GameProfile(UUID.fromString("00000000-0000-4000-8000-000000000023"), "FabricBreakSpeedPlayer"));
            player.setPos(1400.5, 100.0, 1400.5);
            player.setOnGround(true);
            BlockState stone = Blocks.STONE.defaultBlockState();
            BreakSpeedProbeState.interrupt = false;
            float normal = player.getDestroySpeed(stone);
            BreakSpeedProbeState.interrupt = true;
            float interrupt = player.getDestroySpeed(stone);
            root.addProperty("normal_speed", Float.toString(normal));
            root.addProperty("interrupt_speed", Float.toString(interrupt));
            root.addProperty("ok", normal > 0.0F && interrupt < 0.0F);
            player.discard();
            Path outPath = Path.of(outProp);
            if (outPath.getParent() != null) {
                Files.createDirectories(outPath.getParent());
            }
            Files.writeString(outPath,
                    new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create().toJson(root),
                    StandardCharsets.UTF_8);
            LOGGER.info("[BREAKSPEED-FABRIC] Wrote report -> {}", outPath);
        } catch (Throwable t) {
            LOGGER.error("[BREAKSPEED-FABRIC] Failed executing Fabric breakspeed test", t);
            try {
                JsonObject err = new JsonObject();
                err.addProperty("error", t.getClass().getName() + ": " + t.getMessage());
                Path outPath = Path.of(outProp);
                if (outPath.getParent() != null) {
                    Files.createDirectories(outPath.getParent());
                }
                Files.writeString(outPath, err.toString(), StandardCharsets.UTF_8);
            } catch (Throwable ignored) {
                // Best-effort error file write before halt.
            }
        } finally {
            BreakSpeedProbeState.interrupt = false;
            if ("true".equalsIgnoreCase(System.getProperty("artynis.t23.halt", "true"))) {
                server.halt(false);
            }
        }
    }
}
