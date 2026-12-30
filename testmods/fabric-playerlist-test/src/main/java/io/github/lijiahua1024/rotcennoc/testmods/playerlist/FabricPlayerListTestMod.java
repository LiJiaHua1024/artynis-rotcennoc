package io.github.lijiahua1024.rotcennoc.testmods.playerlist;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.mojang.authlib.GameProfile;
import io.netty.channel.Channel;
import io.netty.channel.embedded.EmbeddedChannel;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

public final class FabricPlayerListTestMod implements ModInitializer {
    public static final String MOD_ID = "artynis_fabric_playerlist";
    private static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);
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
            int cx = 1400 >> 4;
            int cz = 1400 >> 4;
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

    private static void attachChannel(Connection connection) {
        try {
            Field channelField = null;
            for (Field f : Connection.class.getDeclaredFields()) {
                if (f.getType() == Channel.class) {
                    channelField = f;
                    break;
                }
            }
            if (channelField == null) {
                throw new IllegalStateException("Connection channel field not found");
            }
            channelField.setAccessible(true);
            channelField.set(connection, new EmbeddedChannel());
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Failed to attach EmbeddedChannel to Connection", e);
        }
    }

    private void runProbe(MinecraftServer server, String outProp) {
        JsonObject root = new JsonObject();
        ServerPlayer player = null;
        try {
            ServerLevel level = server.overworld();
            level.getChunk(1400 >> 4, 1400 >> 4);
            PlayerListProbeState.reset();
            player = new ServerPlayer(server, level,
                    new GameProfile(UUID.fromString("00000000-0000-4000-8000-000000000037"), "PlayerListProbe"));
            player.setPos(1400.5, 100.0, 1400.5);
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
            attachChannel(conn);
            server.getPlayerList().placeNewPlayer(conn, player);
            boolean listed = server.getPlayerList().getPlayers().contains(player);
            root.addProperty("fzzy_injects", PlayerListProbeState.injectCalls);
            root.addProperty("listener_present", PlayerListProbeState.listenerPresent);
            root.addProperty("player_listed", listed);
            boolean ok = PlayerListProbeState.injectCalls >= 1 && PlayerListProbeState.listenerPresent && listed;
            root.addProperty("ok", ok);
            write(outProp, root);
            LOGGER.info("[PLAYERLIST-FABRIC] Wrote report -> {}", outProp);
            if (server.getPlayerList().getPlayers().contains(player)) {
                server.getPlayerList().remove(player);
            }
            player = null;
        } catch (Throwable t) {
            LOGGER.error("[PLAYERLIST-FABRIC] Failed executing Fabric playerlist test", t);
            writeError(outProp, t);
        } finally {
            PlayerListProbeState.reset();
            if (player != null && server.getPlayerList().getPlayers().contains(player)) {
                server.getPlayerList().remove(player);
            }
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
