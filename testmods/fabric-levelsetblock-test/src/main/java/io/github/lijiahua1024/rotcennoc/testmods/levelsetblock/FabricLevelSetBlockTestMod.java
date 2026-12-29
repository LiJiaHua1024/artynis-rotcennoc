package io.github.lijiahua1024.rotcennoc.testmods.levelsetblock;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RedstoneTorchBlock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

public final class FabricLevelSetBlockTestMod implements ModInitializer {
    public static final String MOD_ID = "artynis_fabric_levelsetblock";
    private static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);
    private static final BlockPos POS = new BlockPos(1400, 120, 1400);
    private static final BlockPos TORCH_POS = POS.east();
    private static final int PROBE_TICK = 20;

    private int ticks;
    private boolean done;

    @Override
    public void onInitialize() {
        String outProp = System.getProperty("artynis.t23.out");
        if (outProp == null || outProp.isBlank()) {
            return;
        }
        ServerLifecycleEvents.SERVER_STARTED.register(server -> {
            ServerLevel level = server.overworld();
            int cx = POS.getX() >> 4;
            int cz = POS.getZ() >> 4;
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    level.setChunkForced(cx + dx, cz + dz, true);
                }
            }
            level.getChunk(cx, cz);
        });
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
        ServerLevel level = server.overworld();
        try {
            level.setBlock(POS, Blocks.AIR.defaultBlockState(), 2);
            level.setBlock(TORCH_POS, Blocks.AIR.defaultBlockState(), 2);
            level.setBlock(POS, Blocks.STONE.defaultBlockState(), 2);
            level.setBlock(TORCH_POS, Blocks.REDSTONE_TORCH.defaultBlockState(), 2);
            boolean torchLitBefore = level.getBlockState(TORCH_POS).getValue(RedstoneTorchBlock.LIT);
            LevelSetBlockProbeState.reset();
            boolean returned = level.setBlock(POS, Blocks.REDSTONE_BLOCK.defaultBlockState(), 3);
            boolean torchLitAfter = level.getBlockState(TORCH_POS).getValue(RedstoneTorchBlock.LIT);
            root.addProperty("returned", returned);
            root.addProperty("lithium_hits", LevelSetBlockProbeState.lithiumHits);
            root.addProperty("c2me_hits", LevelSetBlockProbeState.c2meHits);
            root.addProperty("chunk_captured", LevelSetBlockProbeState.chunkCaptured);
            root.addProperty("block_captured", LevelSetBlockProbeState.blockCaptured);
            root.addProperty("old_state_present", LevelSetBlockProbeState.oldStatePresent);
            root.addProperty("new_state_present", LevelSetBlockProbeState.newStatePresent);
            root.addProperty("state_is_redstone_block", level.getBlockState(POS).is(Blocks.REDSTONE_BLOCK));
            root.addProperty("torch_lit_before", torchLitBefore);
            root.addProperty("torch_lit_after", torchLitAfter);
            boolean ok = returned
                    && LevelSetBlockProbeState.lithiumHits >= 1
                    && LevelSetBlockProbeState.c2meHits >= 1
                    && LevelSetBlockProbeState.chunkCaptured
                    && LevelSetBlockProbeState.blockCaptured
                    && LevelSetBlockProbeState.oldStatePresent
                    && LevelSetBlockProbeState.newStatePresent
                    && level.getBlockState(POS).is(Blocks.REDSTONE_BLOCK)
                    && torchLitBefore
                    && !torchLitAfter;
            root.addProperty("ok", ok);
            write(outProp, root);
            LOGGER.info("[LEVELSETBLOCK-FABRIC] Wrote report -> {}", outProp);
        } catch (Throwable t) {
            LOGGER.error("[LEVELSETBLOCK-FABRIC] Failed executing Fabric levelsetblock test", t);
            writeError(outProp, t);
        } finally {
            LevelSetBlockProbeState.reset();
            level.setBlock(POS, Blocks.AIR.defaultBlockState(), 2);
            level.setBlock(TORCH_POS, Blocks.AIR.defaultBlockState(), 2);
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
