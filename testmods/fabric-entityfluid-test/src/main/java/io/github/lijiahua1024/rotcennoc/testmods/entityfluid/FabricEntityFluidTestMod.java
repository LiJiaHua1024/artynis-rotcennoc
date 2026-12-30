package io.github.lijiahua1024.rotcennoc.testmods.entityfluid;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.level.block.Blocks;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

public final class FabricEntityFluidTestMod implements ModInitializer {
    public static final String MOD_ID = "artynis_fabric_entityfluid";
    private static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);
    private static final BlockPos POS = new BlockPos(1400, 100, 1400);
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
        Pig waterPig = null;
        Pig airPig = null;
        try {
            level.getChunk(POS.getX() >> 4, POS.getZ() >> 4);
            EntityFluidProbeState.reset();
            level.setBlockAndUpdate(POS, Blocks.WATER.defaultBlockState());
            waterPig = EntityType.PIG.create(level);
            if (waterPig == null) {
                throw new IllegalStateException("failed to create water pig");
            }
            waterPig.setPos(POS.getX() + 0.5, POS.getY(), POS.getZ() + 0.5);
            waterPig.setNoAi(true);
            boolean waterReturn = waterPig.updateFluidHeightAndDoFluidPushing(FluidTags.WATER, 0.014D);
            double waterHeight = waterPig.getFluidHeight(FluidTags.WATER);

            level.setBlockAndUpdate(POS, Blocks.AIR.defaultBlockState());
            airPig = EntityType.PIG.create(level);
            if (airPig == null) {
                throw new IllegalStateException("failed to create air pig");
            }
            airPig.setPos(POS.getX() + 0.5, POS.getY(), POS.getZ() + 0.5);
            airPig.setNoAi(true);
            boolean airReturn = airPig.updateFluidHeightAndDoFluidPushing(FluidTags.WATER, 0.014D);
            double airHeight = airPig.getFluidHeight(FluidTags.WATER);
            int injects = EntityFluidProbeState.injectCalls;

            root.addProperty("injects", injects);
            root.addProperty("water_return", waterReturn);
            root.addProperty("water_height", waterHeight);
            root.addProperty("air_return", airReturn);
            root.addProperty("air_height", airHeight);
            boolean ok = injects == 2 && waterReturn && waterHeight > 0.0D
                    && !airReturn && airHeight == 0.0D;
            root.addProperty("ok", ok);
            write(outProp, root);
            LOGGER.info("[ENTITYFLUID-FABRIC] Wrote report -> {}", outProp);
        } catch (Throwable t) {
            LOGGER.error("[ENTITYFLUID-FABRIC] Failed executing Fabric entityfluid test", t);
            writeError(outProp, t);
        } finally {
            EntityFluidProbeState.reset();
            if (waterPig != null) {
                waterPig.discard();
            }
            if (airPig != null) {
                airPig.discard();
            }
            level.setBlockAndUpdate(POS, Blocks.AIR.defaultBlockState());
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
