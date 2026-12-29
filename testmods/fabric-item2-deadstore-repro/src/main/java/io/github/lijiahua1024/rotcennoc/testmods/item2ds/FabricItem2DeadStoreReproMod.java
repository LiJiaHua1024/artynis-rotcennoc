package io.github.lijiahua1024.rotcennoc.testmods.item2ds;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Cow;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicBoolean;

public final class FabricItem2DeadStoreReproMod implements ModInitializer {
    private static final Logger LOGGER = LoggerFactory.getLogger("artynis-item2-deadstore-repro");
    private static final String OUT_PATH = System.getProperty("artynis.item2.deadstore.out", "");

    private static volatile int ticks = 0;
    private static final AtomicBoolean EXECUTED = new AtomicBoolean(false);
    private static final AtomicBoolean WRITTEN = new AtomicBoolean(false);
    private static volatile double vyAfter = -999.0D;
    private static volatile String failureReason = "";

    @Override
    public void onInitialize() {
        ServerTickEvents.END_SERVER_TICK.register(this::onEndServerTick);
        Runtime.getRuntime().addShutdownHook(new Thread(FabricItem2DeadStoreReproMod::writeReportOnce, "artynis-item2-ds-report"));
    }

    private void onEndServerTick(MinecraftServer server) {
        if (EXECUTED.get()) return;
        ticks++;
        if (ticks < 2) return;
        if (!EXECUTED.compareAndSet(false, true)) return;
        try {
            ServerLevel level = server.overworld();
            for (int dx = -1; dx <= 1; dx++) {
                for (int dy = -2; dy <= 2; dy++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        level.setBlockAndUpdate(new BlockPos(dx, 180 + dy, dz), Blocks.AIR.defaultBlockState());
                    }
                }
            }
            Cow cow = EntityType.COW.create(level);
            if (cow == null) throw new IllegalStateException("Failed to create Cow");
            cow.moveTo(0.5D, 180.0D, 0.5D, 0.0F, 0.0F);
            cow.setNoAi(false);
            cow.setNoGravity(false);
            cow.setOnGround(false);
            cow.setDeltaMovement(Vec3.ZERO);
            level.addFreshEntity(cow);

            Item2DeadStoreState.ACTIVE.set(true);
            cow.travel(Vec3.ZERO);
            Item2DeadStoreState.ACTIVE.set(false);
            vyAfter = cow.getDeltaMovement().y;
            LOGGER.info("[ITEM2-DEADSTORE] hits={} vyAfter={}", Item2DeadStoreState.HITS.get(), vyAfter);
        } catch (Throwable t) {
            Item2DeadStoreState.ACTIVE.set(false);
            failureReason = t.getClass().getName() + ": " + t.getMessage();
            LOGGER.error("[ITEM2-DEADSTORE] Scenario failed", t);
        } finally {
            writeReportOnce();
            server.halt(false);
        }
    }

    private static void writeReportOnce() {
        if (OUT_PATH.isBlank() || !WRITTEN.compareAndSet(false, true)) return;
        int hits = Item2DeadStoreState.HITS.get();
        boolean passed = failureReason.isEmpty() && hits == 1 && Math.abs(vyAfter) < 1.0E-4D;
        JsonObject obj = new JsonObject();
        obj.addProperty("passed", passed);
        obj.addProperty("hits", hits);
        obj.addProperty("vy_after", vyAfter);
        obj.addProperty("failure_reason", failureReason);
        String json = new GsonBuilder().setPrettyPrinting().create().toJson(obj) + "\n";
        try {
            Path p = Path.of(OUT_PATH);
            if (p.getParent() != null) Files.createDirectories(p.getParent());
            Files.writeString(p, json, StandardCharsets.UTF_8);
        } catch (IOException e) {
            LOGGER.error("[ITEM2-DEADSTORE] Failed writing report", e);
        }
    }
}
