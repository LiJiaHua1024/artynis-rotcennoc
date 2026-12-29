package io.github.lijiahua1024.rotcennoc.verifier.harness;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.lijiahua1024.rotcennoc.verifier.harness.judge.RandomCases;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Executes the cases of one judging run (tools/judge.py).
 *
 * <p>The configuration is a file in the server directory, deleted after reading. No system property
 * takes part, so the process carries none of the markers the fixed-scenario runs have, and the
 * judging seed never enters the game: the file holds concrete cases only.
 */
final class JudgeMode {
    private static final Logger LOGGER = LoggerFactory.getLogger(VerifierHarnessMod.MOD_ID);
    private static final String CASE_FILE = "artynis-cases.json";

    private final JsonObject config;
    private int ticks;

    private JudgeMode(JsonObject config) {
        this.config = config;
    }

    static JudgeMode detect(MinecraftServer server) {
        Path file = server.getServerDirectory().toPath().resolve(CASE_FILE);
        if (!Files.isRegularFile(file)) {
            return null;
        }
        try {
            JsonObject config = JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8))
                    .getAsJsonObject();
            Files.delete(file);
            return new JudgeMode(config);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    void tick(MinecraftServer server) {
        ticks++;
        ServerLevel level = server.overworld();
        if (ticks == 2) {
            forceLoadArenas(level);
        } else if (ticks == 5) {
            try {
                VerifierHarnessMod.stabilizeWorld(server, level);
                runAll(server, level);
            } catch (IOException e) {
                LOGGER.error("Judge run failed", e);
            } finally {
                TraceLogAppender.unbind();
                server.halt(false);
            }
        }
    }

    private void forceLoadArenas(ServerLevel level) {
        for (JsonElement element : config.getAsJsonArray("scenarios")) {
            JsonObject arena = element.getAsJsonObject().getAsJsonObject("arena");
            int x = arena.get("x").getAsInt();
            int z = arena.get("z").getAsInt();
            int reach = arena.get("radius").getAsInt() + 16;
            for (int cx = (x - reach) >> 4; cx <= (x + reach) >> 4; cx++) {
                for (int cz = (z - reach) >> 4; cz <= (z + reach) >> 4; cz++) {
                    level.setChunkForced(cx, cz, true);
                    level.getChunk(cx, cz);
                }
            }
        }
        // Promote the arena chunks to ENTITY_TICKING now, so dropped items are visible to queries.
        level.getChunkSource().tick(() -> true, false);
        for (int i = 0; i < 2000; i++) {
            if (!(level.getChunkSource().pollTask() | level.getServer().pollTask())) {
                break;
            }
        }
    }

    private void runAll(MinecraftServer server, ServerLevel level) throws IOException {
        for (JsonElement element : config.getAsJsonArray("scenarios")) {
            JsonObject arena = element.getAsJsonObject().getAsJsonObject("arena");
            BlockPos center = new BlockPos(arena.get("x").getAsInt(), 100, arena.get("z").getAsInt());
            if (!level.isPositionEntityTicking(center)) {
                throw new IllegalStateException("Judge arena is not entity ticking at " + center);
            }
        }
        Path out = server.getServerDirectory().toPath().resolve(config.get("outDir").getAsString());
        Files.createDirectories(out);
        JsonObject perScenarioMs = new JsonObject();
        long startEpochMs = System.currentTimeMillis();
        for (JsonElement element : config.getAsJsonArray("scenarios")) {
            JsonObject scenario = element.getAsJsonObject();
            String name = scenario.get("name").getAsString();
            long begin = System.nanoTime();
            try (ScenarioContext ctx = ScenarioContext.openTrace(
                    server, out.resolve(name + ".jsonl"), name, 0L, "judge")) {
                TraceLogAppender.bind(ctx);
                try {
                    RandomCases.run(scenario.get("generator").getAsString(), server, level, ctx,
                            scenario.getAsJsonArray("cases"));
                    ctx.complete();
                } catch (Throwable t) {
                    LOGGER.error("Scenario {} crashed", name, t);
                    ctx.crash(t);
                } finally {
                    TraceLogAppender.unbind();
                }
            }
            perScenarioMs.addProperty(name, Math.round((System.nanoTime() - begin) / 1_000_000.0));
        }
        JsonObject timings = new JsonObject();
        timings.addProperty("startEpochMs", startEpochMs);
        timings.addProperty("endEpochMs", System.currentTimeMillis());
        timings.add("scenariosMs", perScenarioMs);
        Files.writeString(out.resolve("timings.json"),
                new GsonBuilder().setPrettyPrinting().create().toJson(timings), StandardCharsets.UTF_8);
    }
}
