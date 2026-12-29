package io.github.lijiahua1024.rotcennoc.testmods.item0;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Cow;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicBoolean;

public final class FabricItem0ReproMod implements ModInitializer {
    private static final Logger LOGGER = LoggerFactory.getLogger("artynis-item0-repro");
    private static final String OUT_PATH = System.getProperty("artynis.item0.out", "");

    private static volatile int ticks = 0;
    private static final AtomicBoolean EXECUTED = new AtomicBoolean(false);
    private static final AtomicBoolean WRITTEN = new AtomicBoolean(false);
    private static volatile float healthAfter = -1.0F;
    private static volatile String failureReason = "";

    @Override
    public void onInitialize() {
        ServerTickEvents.END_SERVER_TICK.register(this::onEndServerTick);
        Runtime.getRuntime().addShutdownHook(new Thread(FabricItem0ReproMod::writeReportOnce, "artynis-item0-report"));
    }

    private void onEndServerTick(MinecraftServer server) {
        if (EXECUTED.get()) return;
        ticks++;
        if (ticks < 2) return;
        if (!EXECUTED.compareAndSet(false, true)) return;
        try {
            ServerLevel level = server.overworld();
            Cow cow = EntityType.COW.create(level);
            if (cow == null) throw new IllegalStateException("Failed to create Cow");
            cow.moveTo(0.5D, 71.0D, 0.5D, 0.0F, 0.0F);
            level.addFreshEntity(cow);
            cow.setHealth(4.0F);

            Item0ReproState.ACTIVE.set(true);
            cow.heal(5.0F);
            Item0ReproState.ACTIVE.set(false);
            healthAfter = cow.getHealth();
            LOGGER.info("[ITEM0-REPRO] Done: hits={} bonus={} health={}", Item0ReproState.HITS.get(), Item0ReproState.LAST_BONUS.get(), healthAfter);
        } catch (Throwable t) {
            Item0ReproState.ACTIVE.set(false);
            failureReason = t.getClass().getName() + ": " + t.getMessage();
            LOGGER.error("[ITEM0-REPRO] Scenario failed", t);
        } finally {
            writeReportOnce();
            server.halt(false);
        }
    }

    private static void writeReportOnce() {
        if (OUT_PATH.isBlank() || !WRITTEN.compareAndSet(false, true)) return;
        int hits = Item0ReproState.HITS.get();
        int bonus = Item0ReproState.LAST_BONUS.get();
        boolean passed = failureReason.isEmpty() && hits == 1 && bonus == 8 && Math.abs(healthAfter - 9.0F) < 0.01F;
        String json = "{
"
                + "  "passed": " + passed + ",
"
                + "  "hits": " + hits + ",
"
                + "  "last_bonus": " + bonus + ",
"
                + "  "health_after": " + healthAfter + ",
"
                + "  "failure_reason": " + jsonStr(failureReason) + "
"
                + "}
";
        try {
            Path p = Path.of(OUT_PATH);
            if (p.getParent() != null) Files.createDirectories(p.getParent());
            Files.writeString(p, json, StandardCharsets.UTF_8);
        } catch (IOException e) {
            LOGGER.error("[ITEM0-REPRO] Failed writing report", e);
        }
    }

    private static String jsonStr(String s) {
        if (s == null) return "null";
        return """ + s.replace("\", "\\").replace(""", "\"").replace("
", "\n").replace("", "\r") + """;
    }
}
