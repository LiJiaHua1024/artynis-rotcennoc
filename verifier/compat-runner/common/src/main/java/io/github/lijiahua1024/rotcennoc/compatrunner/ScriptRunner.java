package io.github.lijiahua1024.rotcennoc.compatrunner;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.authlib.GameProfile;
import net.minecraft.core.BlockPos;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Runs one compat operation script in a dedicated server and records what it observes (D30, task 29).
 * The same source is compiled for Fabric and Forge. It stays inert unless the run file exists in the
 * server directory, which it deletes after reading.
 */
public final class ScriptRunner {
    private static final String RUN_FILE = "artynis-compat-run.json";
    private static final String TRACE_FILE = "artynis-compat-trace.json";
    private static final Gson GSON = new GsonBuilder().serializeNulls().disableHtmlEscaping().setPrettyPrinting().create();

    private static boolean probed;
    private static ScriptRunner active;

    private final MinecraftServer server;
    private final Path traceFile;
    private final JsonArray steps;
    private final int radius;
    private final long seed;
    private final String playerPrefix;
    final BlockPos origin;
    final Map<String, Entity> refs = new HashMap<>();
    final List<ServerPlayer> players = new ArrayList<>();
    private final JsonArray records = new JsonArray();
    private int ticks;
    private int waitTicks;
    private int index;
    private boolean prepared;
    private boolean done;

    private ScriptRunner(MinecraftServer server, Path traceFile, JsonObject doc) {
        this.server = server;
        this.traceFile = traceFile;
        JsonArray at = doc.getAsJsonArray("origin");
        this.origin = new BlockPos(at.get(0).getAsInt(), at.get(1).getAsInt(), at.get(2).getAsInt());
        this.seed = doc.get("seed").getAsLong();
        this.playerPrefix = doc.get("player").getAsString();
        JsonObject script = doc.getAsJsonObject("script");
        this.radius = script.has("radius") ? script.get("radius").getAsInt() : 8;
        this.steps = script.getAsJsonArray("steps");
        writeTrace(false, null);
    }

    public static void onServerTick(MinecraftServer server) {
        if (!probed) {
            probed = true;
            active = load(server);
        }
        if (active != null && !active.done) {
            active.tick();
        }
    }

    private static ScriptRunner load(MinecraftServer server) {
        Path dir = server.getServerDirectory().toPath();
        Path file = dir.resolve(RUN_FILE);
        if (!Files.isRegularFile(file)) {
            return null;
        }
        try {
            JsonObject doc = JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8)).getAsJsonObject();
            Files.delete(file);
            return new ScriptRunner(server, dir.resolve(TRACE_FILE), doc);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private void tick() {
        ticks++;
        ServerLevel level = server.overworld();
        if (ticks == 1) {
            forceChunks(level);
            return;
        }
        if (!prepared) {
            if (!chunksTicking(level)) {
                if (ticks > 1200) {
                    finish("arena chunks never became entity ticking");
                }
                return;
            }
            try {
                prepare(level);
            } catch (Exception e) {
                finish("setup: " + describe(e));
                return;
            }
            prepared = true;
            return;
        }
        for (ServerPlayer player : players) {
            player.tick();
            player.doTick();
        }
        if (waitTicks > 0) {
            waitTicks--;
            return;
        }
        runSteps(level);
    }

    private void runSteps(ServerLevel level) {
        while (index < steps.size()) {
            JsonObject step = steps.get(index).getAsJsonObject();
            String op = step.get("op").getAsString();
            JsonObject entry = new JsonObject();
            entry.addProperty("i", index);
            entry.addProperty("op", op);
            entry.add("label", step.has("label") ? step.get("label") : JsonNull.INSTANCE);
            try {
                // Both loaders start every step from the same world random state.
                level.getRandom().setSeed(seed * 31L + index);
                entry.add("result", new Ops(this, server, level, seed, playerPrefix).run(op, step));
            } catch (Exception e) {
                entry.addProperty("error", describe(e));
                records.add(entry);
                finish("step " + index + " (" + op + ") failed: " + describe(e));
                return;
            }
            records.add(entry);
            index++;
            writeTrace(false, null);
            if (op.equals("tick")) {
                waitTicks = step.get("count").getAsInt() - 1;
                return;
            }
        }
        finish(null);
    }

    private void forceChunks(ServerLevel level) {
        for (int cx = (origin.getX() - radius - 16) >> 4; cx <= (origin.getX() + radius + 16) >> 4; cx++) {
            for (int cz = (origin.getZ() - radius - 16) >> 4; cz <= (origin.getZ() + radius + 16) >> 4; cz++) {
                level.setChunkForced(cx, cz, true);
                level.getChunk(cx, cz);
            }
        }
    }

    private boolean chunksTicking(ServerLevel level) {
        for (int cx = (origin.getX() - radius) >> 4; cx <= (origin.getX() + radius) >> 4; cx++) {
            for (int cz = (origin.getZ() - radius) >> 4; cz <= (origin.getZ() + radius) >> 4; cz++) {
                if (!level.isPositionEntityTicking(new BlockPos((cx << 4) + 8, origin.getY(), (cz << 4) + 8))) {
                    return false;
                }
            }
        }
        return true;
    }

    private void prepare(ServerLevel level) throws Exception {
        for (String command : new String[]{"gamerule doMobSpawning false", "gamerule doDaylightCycle false",
                "gamerule doWeatherCycle false", "gamerule randomTickSpeed 0", "gamerule doFireTick false",
                "time set 6000", "weather clear"}) {
            server.getCommands().getDispatcher().execute(command, source(level));
        }
    }

    net.minecraft.commands.CommandSourceStack source(ServerLevel level) {
        return server.createCommandSourceStack().withLevel(level)
                .withPosition(new Vec3(origin.getX(), origin.getY(), origin.getZ()))
                .withSuppressedOutput().withPermission(4);
    }

    void attach(ServerPlayer player) {
        new SilentListener(server, new Connection(PacketFlow.SERVERBOUND), player);
    }

    static GameProfile profile(long seed, String name) {
        java.util.UUID id = java.util.UUID.nameUUIDFromBytes(
                ("compat:" + seed + ":" + name).getBytes(StandardCharsets.UTF_8));
        return new GameProfile(id, name);
    }

    private static String describe(Exception e) {
        return e.getClass().getName() + ": " + e.getMessage();
    }

    private void finish(String error) {
        done = true;
        writeTrace(error == null, error);
        server.halt(false);
    }

    private void writeTrace(boolean completed, String error) {
        JsonObject root = new JsonObject();
        root.addProperty("format", 1);
        root.addProperty("completed", completed);
        root.addProperty("error", error);
        root.add("steps", records);
        try {
            Files.writeString(traceFile, GSON.toJson(root), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
