package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.game.ClientboundCommandsPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.level.GameType;

import java.util.List;

/**
 * Q0521: {@code net/minecraft/server/MinecraftServer#reloadResources}.
 *
 * <p>Covers {@code MinecraftServer.java.patch#17.1}: calling
 * {@code getPlayerList().sendPlayerPermissionLevel(player)} for each connected player after reload.
 */
public final class Q0521Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0521";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q0521Player", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);
        ServerGamePacketListenerImpl prevConn = player.connection;
        final int[] cmdPackets = new int[]{0};
        boolean placed = false;

        Connection captureNet = new Connection(PacketFlow.SERVERBOUND) {
            @Override
            public boolean isConnected() {
                return true;
            }

            @Override
            public void send(Packet<?> packet) {
                send(packet, null);
            }

            @Override
            public void send(Packet<?> packet, PacketSendListener listener) {
                if (packet instanceof ClientboundCommandsPacket) {
                    cmdPackets[0]++;
                }
            }
        };

        try {
            server.getPlayerList().placeNewPlayer(captureNet, player);
            placed = true;
            cmdPackets[0] = 0;

            List<String> selected = List.copyOf(server.getPackRepository().getSelectedIds());
            server.reloadResources(selected).join();

            JsonObject out = new JsonObject();
            out.addProperty("commandPacketsAfterReload", cmdPackets[0]);
            out.addProperty("sentCommands", cmdPackets[0] > 0);
            ctx.recordReturn("MinecraftServer.reloadResources", out);
        } finally {
            if (placed) {
                server.getPlayerList().remove(player);
            }
            player.connection = prevConn;
        }
    }
}
