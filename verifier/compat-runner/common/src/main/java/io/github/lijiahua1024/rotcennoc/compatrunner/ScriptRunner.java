package io.github.lijiahua1024.rotcennoc.compatrunner;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.authlib.GameProfile;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.Connection;
import net.minecraft.network.ConnectionProtocol;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundBundlePacket;
import net.minecraft.network.protocol.game.ClientboundContainerSetSlotPacket;
import net.minecraft.network.protocol.game.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.game.ClientboundRemoveMobEffectPacket;
import net.minecraft.network.protocol.game.ClientboundSetHealthPacket;
import net.minecraft.network.protocol.game.ClientboundUpdateMobEffectPacket;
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
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Runs one or more action-only compat scripts in a dedicated server and automatically records
 * entities, blocks, scoreboard, events, packets, and mod-injected handler executions/returns
 * (D30, D33, task 30 items 2, 3 & 5).
 */
public final class ScriptRunner {
    private static final String RUN_FILE = "artynis-compat-run.json";
    private static final String TRACE_FILE = "artynis-compat-trace.json";
    private static final Gson GSON = new GsonBuilder().serializeNulls().disableHtmlEscaping().setPrettyPrinting().create();
    private static final Set<String> SNAPSHOT_OPS = Set.of(
            "tick", "use_item", "use_item_on", "attack", "interact", "break_block", "stop_using", "release_using"
    );

    private static boolean probed;
    private static volatile ScriptRunner active;

    private record ScriptSpec(String name, int radius, JsonArray steps, BlockPos origin) {}

    private final MinecraftServer server;
    private final Path traceFile;
    private final long seed;
    private final String playerPrefix;
    private final List<ScriptSpec> scripts;

    int scriptIndex;
    BlockPos origin;
    int radius;
    final Map<String, Entity> refs = new HashMap<>();
    final List<ServerPlayer> players = new ArrayList<>();
    final Set<BlockPos> touchedBlocks = new LinkedHashSet<>();

    private final JsonObject scriptTraces = new JsonObject();
    private JsonArray curSteps = new JsonArray();
    private JsonArray curEvents = new JsonArray();
    private JsonArray curPackets = new JsonArray();
    private JsonObject curPendingStep;

    private int ticks;
    private int waitTicks;
    private int stepIndex;
    private boolean worldPrepared;
    private boolean scriptPrepared;
    private volatile boolean recording;
    private boolean done;

    private ScriptRunner(MinecraftServer server, Path traceFile, JsonObject doc) {
        this.server = server;
        this.traceFile = traceFile;
        JsonArray at = doc.getAsJsonArray("origin");
        BlockPos baseOrigin = new BlockPos(at.get(0).getAsInt(), at.get(1).getAsInt(), at.get(2).getAsInt());
        this.seed = doc.get("seed").getAsLong();
        this.playerPrefix = doc.get("player").getAsString();
        this.scripts = new ArrayList<>();
        if (doc.has("scripts") && doc.get("scripts").isJsonArray()) {
            JsonArray arr = doc.getAsJsonArray("scripts");
            for (int i = 0; i < arr.size(); i++) {
                JsonObject item = arr.get(i).getAsJsonObject();
                String name = item.get("name").getAsString();
                JsonObject s = item.getAsJsonObject("script");
                int r = s.has("radius") ? s.get("radius").getAsInt() : 8;
                scripts.add(new ScriptSpec(name, r, s.getAsJsonArray("steps"), baseOrigin.offset(i * 128, 0, 0)));
            }
        } else {
            JsonObject s = doc.getAsJsonObject("script");
            int r = s.has("radius") ? s.get("radius").getAsInt() : 8;
            scripts.add(new ScriptSpec("script.json", r, s.getAsJsonArray("steps"), baseOrigin));
        }
        this.origin = scripts.isEmpty() ? baseOrigin : scripts.get(0).origin();
        this.radius = scripts.isEmpty() ? 8 : scripts.get(0).radius();
        writeTrace(false, null);
    }

    public static void onServerTick(MinecraftServer server) {
        if (!probed) {
            probed = true;
            active = load(server);
        }
        ScriptRunner r = active;
        if (r != null && !r.done) {
            r.tick();
        }
    }

    public static boolean isRecording() {
        ScriptRunner r = active;
        return r != null && r.recording && !r.done;
    }

    public static boolean isInActiveArena(Entity entity) {
        ScriptRunner r = active;
        if (r == null || !r.recording || entity == null) {
            return false;
        }
        if (r.refs.containsValue(entity)) {
            return true;
        }
        return r.inBounds(entity.getX(), entity.getY(), entity.getZ());
    }

    public static boolean isInActiveArena(BlockPos pos) {
        ScriptRunner r = active;
        if (r == null || !r.recording || pos == null) {
            return false;
        }
        return r.inBounds(pos.getX(), pos.getY(), pos.getZ());
    }

    public static void recordEvent(String name, JsonObject data) {
        ScriptRunner r = active;
        if (r == null || !r.recording || r.done) {
            return;
        }
        JsonObject entry = new JsonObject();
        entry.addProperty("step", r.stepIndex);
        entry.addProperty("name", name);
        if (data != null) {
            entry.add("data", data);
        }
        r.curEvents.add(entry);
    }

    public static JsonArray relativePos(BlockPos pos) {
        ScriptRunner r = active;
        JsonArray a = new JsonArray();
        if (r != null && r.origin != null && pos != null) {
            a.add(pos.getX() - r.origin.getX());
            a.add(pos.getY() - r.origin.getY());
            a.add(pos.getZ() - r.origin.getZ());
        }
        return a;
    }

    public static String describeEntityType(Entity entity) {
        return entity == null ? "null" : Observe.entityType(entity);
    }

    private boolean inBounds(double x, double y, double z) {
        int margin = radius + 8;
        return Math.abs(x - origin.getX()) <= margin
                && Math.abs(z - origin.getZ()) <= margin
                && y >= origin.getY() - 16
                && y <= origin.getY() + 64;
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
            for (ScriptSpec spec : scripts) {
                forceChunks(level, spec.origin(), spec.radius());
            }
            return;
        }
        if (!worldPrepared) {
            for (ScriptSpec spec : scripts) {
                if (!chunksTicking(level, spec.origin(), spec.radius())) {
                    if (ticks > 1200) {
                        finish("arena chunks never became entity ticking");
                    }
                    return;
                }
            }
            try {
                prepareWorld(level);
            } catch (Exception e) {
                finish("setup: " + describe(e));
                return;
            }
            worldPrepared = true;
            return;
        }
        if (scriptIndex >= scripts.size()) {
            finish(null);
            return;
        }
        ScriptSpec spec = scripts.get(scriptIndex);
        if (!scriptPrepared) {
            beginScriptRun(spec);
            scriptPrepared = true;
            if (spec.steps().isEmpty()) {
                completeCurrentScript(level, spec);
                return;
            }
        }
        for (ServerPlayer player : players) {
            player.tick();
            player.doTick();
        }
        if (waitTicks > 0) {
            waitTicks--;
            return;
        }
        if (curPendingStep != null) {
            // Tick wait finished: capture post-tick machine snapshot before advancing to next step.
            curPendingStep.add("snapshot", new Observe(this, server, level).snapshot());
            curSteps.add(curPendingStep);
            curPendingStep = null;
            stepIndex++;
        }
        runSteps(level, spec);
    }

    private void beginScriptRun(ScriptSpec spec) {
        this.origin = spec.origin();
        this.radius = spec.radius();
        this.refs.clear();
        this.players.clear();
        this.touchedBlocks.clear();
        this.curSteps = new JsonArray();
        this.curEvents = new JsonArray();
        this.curPackets = new JsonArray();
        this.curPendingStep = null;
        this.stepIndex = 0;
        this.waitTicks = 0;
        this.recording = true;
        CompatProbeBridge.beginScript(spec.name());
        CompatProbeBridge.setStep(0);
    }

    private void completeCurrentScript(ServerLevel level, ScriptSpec spec) {
        JsonObject finalSnapshot;
        if (curSteps.size() > 0 && curSteps.get(curSteps.size() - 1).getAsJsonObject().has("snapshot")) {
            finalSnapshot = curSteps.get(curSteps.size() - 1).getAsJsonObject().getAsJsonObject("snapshot");
        } else {
            finalSnapshot = new Observe(this, server, level).snapshot();
        }
        this.recording = false;
        CompatProbeBridge.endScript();
        JsonObject sTrace = new JsonObject();
        sTrace.add("steps", curSteps);
        sTrace.add("final", finalSnapshot);
        sTrace.add("events", curEvents);
        sTrace.add("packets", curPackets);
        sTrace.add("modInjections", CompatProbeBridge.snapshotScript(spec.name()));
        scriptTraces.add(spec.name(), sTrace);
        scriptIndex++;
        scriptPrepared = false;
        writeTrace(false, null);
        if (scriptIndex >= scripts.size()) {
            finish(null);
        }
    }

    private void runSteps(ServerLevel level, ScriptSpec spec) {
        JsonArray steps = spec.steps();
        while (stepIndex < steps.size()) {
            JsonObject step = steps.get(stepIndex).getAsJsonObject();
            String op = step.get("op").getAsString();
            CompatProbeBridge.setStep(stepIndex);
            JsonObject entry = new JsonObject();
            entry.addProperty("i", stepIndex);
            entry.addProperty("op", op);
            try {
                // Both loaders start every step from the same world random state.
                level.getRandom().setSeed(seed * 31L + scriptIndex * 1009L + stepIndex);
                entry.add("result", new Ops(this, server, level, seed ^ (scriptIndex * 1315423911L), playerPrefix)
                        .run(op, step));
            } catch (Exception e) {
                entry.addProperty("error", describe(e));
                curSteps.add(entry);
                this.recording = false;
                CompatProbeBridge.endScript();
                JsonObject failedScript = new JsonObject();
                failedScript.add("steps", curSteps);
                failedScript.add("events", curEvents);
                failedScript.add("packets", curPackets);
                failedScript.add("modInjections", CompatProbeBridge.snapshotScript(spec.name()));
                scriptTraces.add(spec.name(), failedScript);
                finish("script " + spec.name() + " step " + stepIndex + " (" + op + ") failed: " + describe(e));
                return;
            }
            if (op.equals("tick")) {
                curPendingStep = entry;
                waitTicks = step.get("count").getAsInt() - 1;
                return;
            }
            if (SNAPSHOT_OPS.contains(op) || stepIndex == steps.size() - 1) {
                entry.add("snapshot", new Observe(this, server, level).snapshot());
            }
            curSteps.add(entry);
            stepIndex++;
            writeTrace(false, null);
        }
        completeCurrentScript(level, spec);
    }

    void recordPacket(String playerRef, Packet<?> packet) {
        if (!recording || done) {
            return;
        }
        if (packet instanceof ClientboundBundlePacket bundle) {
            for (Packet<?> sub : bundle.subPackets()) {
                recordPacket(playerRef, sub);
            }
            return;
        }
        JsonObject p = new JsonObject();
        p.addProperty("step", stepIndex);
        p.addProperty("player", playerRef);
        p.addProperty("packetId", resolvePacketId(packet));
        if (packet instanceof ClientboundCustomPayloadPacket custom) {
            p.addProperty("channel", custom.getIdentifier().toString());
            FriendlyByteBuf buf = custom.getData();
            try {
                p.addProperty("bytes", buf.readableBytes());
            } finally {
                buf.release();
            }
        } else if (packet instanceof ClientboundBlockUpdatePacket blk) {
            p.add("pos", relativePos(blk.getPos()));
            p.addProperty("state", Observe.describeBlockState(blk.getBlockState()));
        } else if (packet instanceof ClientboundContainerSetSlotPacket slot) {
            p.addProperty("containerId", slot.getContainerId());
            p.addProperty("slot", slot.getSlot());
            p.add("item", Observe.describeItem(slot.getItem()));
        } else if (packet instanceof ClientboundSetHealthPacket health) {
            p.addProperty("health", Observe.round(health.getHealth()));
            p.addProperty("food", health.getFood());
        } else if (packet instanceof ClientboundUpdateMobEffectPacket eff) {
            p.addProperty("effect", String.valueOf(BuiltInRegistries.MOB_EFFECT.getKey(eff.getEffect())));
            p.addProperty("amplifier", eff.getEffectAmplifier());
            p.addProperty("duration", eff.getEffectDurationTicks());
        } else if (packet instanceof ClientboundRemoveMobEffectPacket rem) {
            p.addProperty("effect", String.valueOf(BuiltInRegistries.MOB_EFFECT.getKey(rem.getEffect())));
        }
        curPackets.add(p);
    }

    private static String resolvePacketId(Packet<?> packet) {
        ConnectionProtocol protocol = ConnectionProtocol.getProtocolForPacket(packet);
        if (protocol != null && protocol != ConnectionProtocol.HANDSHAKING) {
            int id = protocol.getPacketId(PacketFlow.CLIENTBOUND, packet);
            if (id >= 0) {
                return protocol.name() + ":S2C:" + id;
            }
        }
        return "CUSTOM:" + packet.getClass().getSimpleName();
    }

    private void forceChunks(ServerLevel level, BlockPos center, int r) {
        for (int cx = (center.getX() - r - 16) >> 4; cx <= (center.getX() + r + 16) >> 4; cx++) {
            for (int cz = (center.getZ() - r - 16) >> 4; cz <= (center.getZ() + r + 16) >> 4; cz++) {
                level.setChunkForced(cx, cz, true);
                level.getChunk(cx, cz);
            }
        }
    }

    private boolean chunksTicking(ServerLevel level, BlockPos center, int r) {
        for (int cx = (center.getX() - r) >> 4; cx <= (center.getX() + r) >> 4; cx++) {
            for (int cz = (center.getZ() - r) >> 4; cz <= (center.getZ() + r) >> 4; cz++) {
                if (!level.isPositionEntityTicking(new BlockPos((cx << 4) + 8, center.getY(), (cz << 4) + 8))) {
                    return false;
                }
            }
        }
        return true;
    }

    private void prepareWorld(ServerLevel level) throws Exception {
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

    void attach(String playerRef, ServerPlayer player) {
        new SilentListener(this, playerRef, server, new Connection(PacketFlow.SERVERBOUND), player);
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
        recording = false;
        CompatProbeBridge.flush();
        writeTrace(error == null, error);
        server.halt(false);
    }

    private void writeTrace(boolean completed, String error) {
        JsonObject root = new JsonObject();
        root.addProperty("format", 2);
        root.addProperty("completed", completed);
        root.addProperty("error", error);
        root.add("scripts", scriptTraces);
        // Backwards-compatible top-level view of the primary script.json
        if (scriptTraces.has("script.json")) {
            JsonObject primary = scriptTraces.getAsJsonObject("script.json");
            root.add("steps", primary.get("steps"));
        } else {
            root.add("steps", curSteps);
        }
        try {
            Files.writeString(traceFile, GSON.toJson(root), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
