package io.github.lijiahua1024.rotcennoc.testmods.phantom;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.mojang.authlib.GameProfile;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.stats.Stats;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.monster.Phantom;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.levelgen.PhantomSpawner;
import net.minecraft.world.phys.AABB;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

/**
 * Fabric-side test mod for the Task 23 phantom conflict group.
 * Its mixin mimics architectury's PhantomSpawner injection:
 * @Inject(INVOKE Phantom.finalizeSpawn, ordinal=0, shift=BEFORE, cancellable=true, locals=CAPTURE_FAILSOFT).
 */
public final class FabricPhantomTestMod implements ModInitializer {
    public static final String MOD_ID = "artynis_fabric_phantom";
    private static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);
    private static final BlockPos BASE = new BlockPos(1400, 100, 1400);
    private static final AABB BOX = new AABB(1380.0, 100.0, 1380.0, 1420.0, 150.0, 1420.0);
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
            int cx = BASE.getX() >> 4;
            int cz = BASE.getZ() >> 4;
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

    private static void attachStub(MinecraftServer server, ServerPlayer player) {
        Connection conn = new Connection(PacketFlow.SERVERBOUND) {
            @Override
            public boolean isConnected() {
                return true;
            }

            @Override
            public void send(Packet<?> packet) {
            }

            @Override
            public void send(Packet<?> packet, PacketSendListener listener) {
            }
        };
        player.connection = new ServerGamePacketListenerImpl(server, conn, player) {
            @Override
            public void send(Packet<?> packet) {
            }

            @Override
            public void send(Packet<?> packet, PacketSendListener listener) {
            }
        };
    }

    private static Field findIntField(Class<?> cls) {
        for (Field f : cls.getDeclaredFields()) {
            if (f.getType() == int.class) {
                f.setAccessible(true);
                return f;
            }
        }
        throw new IllegalStateException("int field not found in " + cls.getName());
    }

    private void runProbe(MinecraftServer server, String outProp) {
        JsonObject root = new JsonObject();
        ServerLevel level = server.overworld();
        ServerPlayer player = null;
        try {
            int cx = BASE.getX() >> 4;
            int cz = BASE.getZ() >> 4;
            level.getChunk(cx, cz).setInhabitedTime(3600000L);
            server.setDifficulty(Difficulty.HARD, true);
            level.setDayTime(18000L);
            level.updateSkyBrightness();

            player = new ServerPlayer(server, level,
                    new GameProfile(UUID.fromString("00000000-0000-4000-8000-000000000034"), "FabricPhantomPlayer"));
            attachStub(server, player);
            player.gameMode.changeGameModeForPlayer(GameType.SURVIVAL);
            player.setPos(BASE.getX() + 0.5, BASE.getY(), BASE.getZ() + 0.5);
            player.getStats().setValue(player, Stats.CUSTOM.get(Stats.TIME_SINCE_REST), Integer.MAX_VALUE);
            level.players().add(player);

            PhantomSpawner spawner = new PhantomSpawner();
            Field nextTick = findIntField(PhantomSpawner.class);
            clearPhantoms(level);

            // Case 1: normal spawn with mimic observing
            PhantomProbeState.reset();
            PhantomProbeState.cancel = false;
            boolean spawned = false;
            for (int attempt = 0; attempt < 60 && !spawned; attempt++) {
                nextTick.setInt(spawner, 0);
                int ret = spawner.tick(level, true, true);
                if (ret > 0) {
                    spawned = true;
                }
            }
            boolean hitNormal = PhantomProbeState.hits >= 1;
            boolean phantomAddedNormal = !level.getEntitiesOfClass(Phantom.class, BOX).isEmpty();
            clearPhantoms(level);

            // Case 2: mimic cancels the spawn
            PhantomProbeState.reset();
            PhantomProbeState.cancel = true;
            boolean cancelHit = false;
            int retCancel = -1;
            for (int attempt = 0; attempt < 80 && !cancelHit; attempt++) {
                nextTick.setInt(spawner, 0);
                retCancel = spawner.tick(level, true, true);
                if (PhantomProbeState.hits > 0) {
                    cancelHit = true;
                }
            }
            boolean phantomAddedOnCancel = !level.getEntitiesOfClass(Phantom.class, BOX).isEmpty();

            root.addProperty("hitNormal", hitNormal);
            root.addProperty("spawnedNormal", spawned);
            root.addProperty("phantomAddedNormal", phantomAddedNormal);
            root.addProperty("hitCancel", cancelHit);
            root.addProperty("cancelReturned", retCancel);
            root.addProperty("phantomAddedOnCancel", phantomAddedOnCancel);
            boolean ok = hitNormal && spawned && phantomAddedNormal
                    && cancelHit && retCancel == 0 && !phantomAddedOnCancel;
            root.addProperty("ok", ok);
            write(outProp, root);
            LOGGER.info("[PHANTOM-FABRIC] Wrote report -> {}", outProp);
        } catch (Throwable t) {
            LOGGER.error("[PHANTOM-FABRIC] Failed executing Fabric phantom test", t);
            writeError(outProp, t);
        } finally {
            clearPhantoms(level);
            if (player != null) {
                level.players().remove(player);
                player.discard();
            }
            PhantomProbeState.reset();
            if ("true".equalsIgnoreCase(System.getProperty("artynis.t23.halt", "true"))) {
                server.halt(false);
            }
        }
    }

    private static void clearPhantoms(ServerLevel level) {
        List<Phantom> phantoms = level.getEntitiesOfClass(Phantom.class, BOX);
        for (Phantom phantom : phantoms) {
            phantom.discard();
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
