package io.github.lijiahua1024.rotcennoc.verifier.harness;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.GameRules;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.fml.common.Mod;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;

/**
 * In-game Forge mod that executes verifier scenarios deterministically and writes TraceWriter JSONL files.
 *
 * Activated when system property {@code rotcennoc.verifier.out} is set.
 * Properties:
 *   -Drotcennoc.verifier.out=<trace-dir>
 *   -Drotcennoc.verifier.side=<side-name>            (default: forge-server)
 *   -Drotcennoc.verifier.seed=<long>                (default: 20261226)
 *   -Drotcennoc.verifier.phase=<main|reload>        (default: main)
 *   -Drotcennoc.verifier.scenarios=<csv|all>        (default: all)
 */
@Mod(VerifierHarnessMod.MOD_ID)
public final class VerifierHarnessMod {
    public static final String MOD_ID = "rotcennoc_verifier";
    private static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);
    private static final int TRIGGER_TICK = 5;
    private static final long RELOAD_TICK_OFFSET = 100L;

    private boolean chunksForced;
    private boolean executed;
    private int ticks;

    public VerifierHarnessMod() {
        TraceLogAppender.install();
        MinecraftForge.EVENT_BUS.addListener(this::onServerTick);
    }

    private void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || executed) {
            return;
        }
        String outProp = System.getProperty("rotcennoc.verifier.out");
        if (outProp == null || outProp.isBlank()) {
            return;
        }
        ticks++;
        if (!chunksForced && ticks == 2) {
            chunksForced = true;
            Scenarios.forceLoadArenaChunks(event.getServer().overworld());
            return;
        }
        if (ticks < TRIGGER_TICK) {
            return;
        }
        executed = true;

        MinecraftServer server = event.getServer();
        ServerLevel level = server.overworld();
        stabilizeWorld(server, level);

        Path outDir = Path.of(outProp);
        String side = System.getProperty("rotcennoc.verifier.side", "forge-server");
        long seed = Long.parseLong(System.getProperty("rotcennoc.verifier.seed", "20261226"));
        String phase = System.getProperty("rotcennoc.verifier.phase", "main");
        String scenProp = System.getProperty("rotcennoc.verifier.scenarios", "all");
        List<String> requested = "all".equalsIgnoreCase(scenProp)
                ? Scenarios.ALL
                : Arrays.stream(scenProp.split(",")).map(String::strip).filter(s -> !s.isEmpty()).toList();

        JsonObject timings = new JsonObject();
        timings.addProperty("phase", phase);
        timings.addProperty("scenarioCount", requested.size());
        JsonObject perScenarioMs = new JsonObject();

        try {
            Files.createDirectories(outDir);
            if ("reload".equals(phase)) {
                for (String name : requested) {
                    if (!"s09_block_entity_save_reload".equals(name)) {
                        continue;
                    }
                    long t0 = System.nanoTime();
                    runReloadScenario(server, level, outDir, name, seed, side);
                    perScenarioMs.addProperty(name, (System.nanoTime() - t0) / 1_000_000.0);
                }
            } else {
                for (String name : requested) {
                    long t0 = System.nanoTime();
                    if ("s09_block_entity_save_reload".equals(name)) {
                        runSaveStageScenario(server, level, outDir, name, seed, side);
                    } else {
                        runSingleScenario(server, level, outDir, name, seed, side);
                    }
                    perScenarioMs.addProperty(name, (System.nanoTime() - t0) / 1_000_000.0);
                }
            }
            timings.add("scenariosMs", perScenarioMs);
            Path timingFile = outDir.resolve("timings-" + phase + ".json");
            Files.writeString(timingFile,
                    new GsonBuilder().setPrettyPrinting().create().toJson(timings), StandardCharsets.UTF_8);
        } catch (Throwable t) {
            LOGGER.error("Verifier harness top-level failure", t);
        } finally {
            TraceLogAppender.unbind();
            server.halt(false);
        }
    }

    private static void stabilizeWorld(MinecraftServer server, ServerLevel level) {
        GameRules rules = server.getGameRules();
        rules.getRule(GameRules.RULE_DOMOBSPAWNING).set(false, server);
        rules.getRule(GameRules.RULE_DAYLIGHT).set(false, server);
        rules.getRule(GameRules.RULE_WEATHER_CYCLE).set(false, server);
        rules.getRule(GameRules.RULE_RANDOMTICKING).set(0, server);
        level.setDayTime(6000L);
    }

    private static void runSingleScenario(MinecraftServer server, ServerLevel level, Path outDir,
                                          String name, long seed, String side) throws IOException {
        Path traceFile = outDir.resolve(name + ".jsonl");
        try (ScenarioContext ctx = ScenarioContext.openTrace(server, traceFile, name, seed, side)) {
            TraceLogAppender.bind(ctx);
            try {
                Scenarios.runMain(name, server, level, ctx, seed);
                ctx.complete();
            } catch (Throwable t) {
                LOGGER.error("Scenario {} crashed", name, t);
                ctx.crash(t);
            } finally {
                TraceLogAppender.unbind();
            }
        }
    }

    private static void runSaveStageScenario(MinecraftServer server, ServerLevel level, Path outDir,
                                             String name, long seed, String side) throws IOException {
        Path stageFile = outDir.resolve(name + ".phase1.stage");
        Path traceFile = outDir.resolve(name + ".jsonl");
        try (ScenarioContext ctx = ScenarioContext.openStage(server, stageFile)) {
            TraceLogAppender.bind(ctx);
            try {
                Scenarios.runMain(name, server, level, ctx, seed);
            } catch (Throwable t) {
                LOGGER.error("Scenario {} save phase crashed", name, t);
                TraceLogAppender.unbind();
                try (ScenarioContext crashCtx = ScenarioContext.openReloadTrace(
                        server, stageFile, traceFile, name, seed, side, RELOAD_TICK_OFFSET)) {
                    crashCtx.crash(t);
                }
            } finally {
                TraceLogAppender.unbind();
            }
        }
    }

    private static void runReloadScenario(MinecraftServer server, ServerLevel level, Path outDir,
                                          String name, long seed, String side) throws IOException {
        Path stageFile = outDir.resolve(name + ".phase1.stage");
        Path traceFile = outDir.resolve(name + ".jsonl");
        if (Files.exists(traceFile)) {
            // Save phase already crashed and wrote crash trace; do not overwrite it.
            return;
        }
        try (ScenarioContext ctx = ScenarioContext.openReloadTrace(
                server, stageFile, traceFile, name, seed, side, RELOAD_TICK_OFFSET)) {
            TraceLogAppender.bind(ctx);
            try {
                Scenarios.runReload(name, server, level, ctx);
                ctx.complete();
            } catch (Throwable t) {
                LOGGER.error("Scenario {} reload phase crashed", name, t);
                ctx.crash(t);
            } finally {
                TraceLogAppender.unbind();
            }
        } finally {
            Files.deleteIfExists(stageFile);
        }
    }
}
