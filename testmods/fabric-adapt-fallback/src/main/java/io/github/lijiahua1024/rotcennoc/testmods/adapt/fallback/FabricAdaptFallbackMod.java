package io.github.lijiahua1024.rotcennoc.testmods.adapt.fallback;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Cow;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Pure Fabric test driver (D15, Criterion 3): triggers FarmBlock#fallOn with fallDistance=5.0F
 * so the farmland deterministically tramples to dirt and verifies the unadaptable Mixin executed.
 */
public final class FabricAdaptFallbackMod implements ModInitializer {
    private static final Logger LOGGER = LoggerFactory.getLogger("artynis-adapt-fallback-test");
    private static final String OUT_PATH = System.getProperty("artynis.adapt.fallbackOut", "");

    private static volatile int ticks = 0;
    private static final AtomicBoolean EXECUTED = new AtomicBoolean(false);
    private static final AtomicBoolean WRITTEN = new AtomicBoolean(false);
    private static volatile boolean turnedToDirt = false;
    private static volatile String failureReason = "";

    @Override
    public void onInitialize() {
        ServerTickEvents.END_SERVER_TICK.register(this::onEndServerTick);
        Runtime.getRuntime().addShutdownHook(new Thread(FabricAdaptFallbackMod::writeReportOnce, "AdaptFallback-Report"));
    }

    private void onEndServerTick(MinecraftServer server) {
        if (EXECUTED.get()) return;
        ticks++;
        if (ticks < 2) return;
        if (!EXECUTED.compareAndSet(false, true)) return;

        try {
            ServerLevel level = server.overworld();
            BlockPos pos = new BlockPos(0, 70, 0);
            BlockState farmland = Blocks.FARMLAND.defaultBlockState();
            level.setBlock(pos, farmland, 3);
            Cow cow = EntityType.COW.create(level);
            if (cow == null) throw new IllegalStateException("Failed to create Cow");
            cow.moveTo(0.5D, 71.0D, 0.5D, 0.0F, 0.0F);
            level.addFreshEntity(cow);

            FallbackTestState.ACTIVE.set(true);
            Blocks.FARMLAND.fallOn(level, farmland, pos, cow, 5.0F);
            FallbackTestState.ACTIVE.set(false);

            turnedToDirt = level.getBlockState(pos).is(Blocks.DIRT);
            LOGGER.info("[ADAPT-FALLBACK] Done: hits={} turnedToDirt={}", FallbackTestState.HITS.get(), turnedToDirt);
        } catch (Throwable t) {
            FallbackTestState.ACTIVE.set(false);
            failureReason = t.getClass().getName() + ": " + t.getMessage();
            LOGGER.error("[ADAPT-FALLBACK] Scenario failed", t);
        } finally {
            writeReportOnce();
            server.halt(false);
        }
    }

    private static void writeReportOnce() {
        if (OUT_PATH.isBlank() || !WRITTEN.compareAndSet(false, true)) return;
        boolean passed = failureReason.isEmpty() && FallbackTestState.HITS.get() == 1 && turnedToDirt;
        String json = "{\n"
                + "  \"passed\": " + passed + ",\n"
                + "  \"hits\": " + FallbackTestState.HITS.get() + ",\n"
                + "  \"turned_to_dirt\": " + turnedToDirt + ",\n"
                + "  \"failure_reason\": " + jsonStr(failureReason) + "\n"
                + "}\n";
        try {
            Path p = Path.of(OUT_PATH);
            if (p.getParent() != null) Files.createDirectories(p.getParent());
            Files.writeString(p, json, StandardCharsets.UTF_8);
        } catch (IOException e) {
            LOGGER.error("[ADAPT-FALLBACK] Failed writing report to {}", OUT_PATH, e);
        }
    }

    private static String jsonStr(String s) {
        if (s == null) return "null";
        return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n").replace("\r", "\\r") + "\"";
    }
}
