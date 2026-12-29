package io.github.lijiahua1024.rotcennoc.testmods.breathe;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.level.block.Blocks;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

public final class FabricBreatheTestMod implements ModInitializer {
    public static final String MOD_ID = "artynis_fabric_breathe";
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
        Pig drownPig = null;
        Pig refillPig = null;
        try {
            level.getChunk(POS.getX() >> 4, POS.getZ() >> 4);
            level.setBlockAndUpdate(POS, Blocks.WATER.defaultBlockState());
            drownPig = EntityType.PIG.create(level);
            if (drownPig == null) {
                throw new IllegalStateException("failed to create pig");
            }
            drownPig.setPos(POS.getX() + 0.5, POS.getY(), POS.getZ() + 0.5);
            drownPig.setNoAi(true);
            drownPig.setAirSupply(-19);
            drownPig.setHealth(10.0F);
            BreatheProbeState.reset();
            drownPig.baseTick();
            int drownModify = BreatheProbeState.modifyCalls;
            int drownAir = drownPig.getAirSupply();
            float drownHealth = drownPig.getHealth();

            level.setBlockAndUpdate(POS, Blocks.AIR.defaultBlockState());
            refillPig = EntityType.PIG.create(level);
            if (refillPig == null) {
                throw new IllegalStateException("failed to create refill pig");
            }
            refillPig.setPos(POS.getX() + 0.5, POS.getY(), POS.getZ() + 0.5);
            refillPig.setNoAi(true);
            refillPig.setAirSupply(100);
            BreatheProbeState.reset();
            refillPig.baseTick();
            int refillModify = BreatheProbeState.modifyCalls;
            int refillAir = refillPig.getAirSupply();

            root.addProperty("drown_modify", drownModify);
            root.addProperty("drown_air", drownAir);
            root.addProperty("drown_health", drownHealth);
            root.addProperty("refill_modify", refillModify);
            root.addProperty("refill_air", refillAir);
            boolean ok = drownModify == 8 && drownAir == 0 && drownHealth == 8.0F
                    && refillModify == 0 && refillAir == 104;
            root.addProperty("ok", ok);
            write(outProp, root);
            LOGGER.info("[BREATHE-FABRIC] Wrote report -> {}", outProp);
        } catch (Throwable t) {
            LOGGER.error("[BREATHE-FABRIC] Failed executing Fabric breathe test", t);
            writeError(outProp, t);
        } finally {
            BreatheProbeState.reset();
            if (drownPig != null) {
                drownPig.discard();
            }
            if (refillPig != null) {
                refillPig.discard();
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
