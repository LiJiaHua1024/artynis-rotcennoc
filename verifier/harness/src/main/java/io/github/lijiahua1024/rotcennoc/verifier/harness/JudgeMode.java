package io.github.lijiahua1024.rotcennoc.verifier.harness;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.lijiahua1024.rotcennoc.verifier.harness.judge.RandomCases;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.storage.ServerLevelData;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;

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
    /** Chunks the cases use. Entity queries only see them once they are entity ticking. */
    private final List<ChunkPos> arenaChunks = new ArrayList<>();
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
            if (arena == null) {
                continue;
            }
            int x = arena.get("x").getAsInt();
            int z = arena.get("z").getAsInt();
            int radius = arena.get("radius").getAsInt();
            int minX = (x - radius) >> 4;
            int maxX = (x + radius) >> 4;
            int minZ = (z - radius) >> 4;
            int maxZ = (z + radius) >> 4;
            for (int cx = minX; cx <= maxX; cx++) {
                for (int cz = minZ; cz <= maxZ; cz++) {
                    level.setChunkForced(cx, cz, true);
                    arenaChunks.add(new ChunkPos(cx, cz));
                }
            }
            // Entity ticking needs the neighbours two chunks out to be generated: load them now.
            for (int cx = minX - 2; cx <= maxX + 2; cx++) {
                for (int cz = minZ - 2; cz <= maxZ + 2; cz++) {
                    level.getChunk(cx, cz);
                }
            }
        }
        // Pump chunk tasks until every arena chunk is promoted; worker threads may still be busy.
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(60);
        while (!entityTicking(level) && System.nanoTime() < deadline) {
            level.getChunkSource().tick(() -> true, false);
            if (!(level.getChunkSource().pollTask() | level.getServer().pollTask())) {
                LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(1));
            }
        }
    }

    private boolean entityTicking(ServerLevel level) {
        return arenaChunks.stream().allMatch(chunk -> level.isPositionEntityTicking(chunk.getWorldPosition()));
    }

    private void runAll(MinecraftServer server, ServerLevel level) throws IOException {
        Path out = server.getServerDirectory().toPath().resolve(config.get("outDir").getAsString());
        Files.createDirectories(out);
        if (!entityTicking(level)) {
            // The harness could not prepare the world: nothing can be concluded from this run.
            String error = "arena chunks did not become entity ticking within 60s";
            LOGGER.error(error);
            Files.writeString(out.resolve("harness-error.txt"), error, StandardCharsets.UTF_8);
            return;
        }
        JsonObject perScenarioMs = new JsonObject();
        long startEpochMs = System.currentTimeMillis();
        for (JsonElement element : config.getAsJsonArray("scenarios")) {
            JsonObject scenario = element.getAsJsonObject();
            String name = scenario.get("name").getAsString();
            // Random clock values, so a submission cannot recognise the judge by a freshly started world.
            level.setDayTime(scenario.get("dayTime").getAsLong());
            ((ServerLevelData) level.getLevelData()).setGameTime(scenario.get("gameTime").getAsLong());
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
