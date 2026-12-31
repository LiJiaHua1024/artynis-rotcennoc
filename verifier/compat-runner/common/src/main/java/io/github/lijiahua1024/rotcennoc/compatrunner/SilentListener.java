package io.github.lijiahua1024.rotcennoc.compatrunner;

import net.minecraft.network.Connection;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;

/**
 * Connection handler of a scripted player: there is no real client socket, so packets are captured
 * by {@link ScriptRunner} for machine-recorded observation (D33, task 30 item 3).
 */
final class SilentListener extends ServerGamePacketListenerImpl {
    private final ScriptRunner runner;
    private final String playerRef;

    SilentListener(ScriptRunner runner, String playerRef, MinecraftServer server, Connection connection,
                   ServerPlayer player) {
        super(server, connection, player);
        this.runner = runner;
        this.playerRef = playerRef;
    }

    @Override
    public void send(Packet<?> packet) {
        if (packet != null) {
            runner.recordPacket(playerRef, packet);
        }
    }

    @Override
    public void send(Packet<?> packet, PacketSendListener listener) {
        if (packet != null) {
            runner.recordPacket(playerRef, packet);
        }
    }
}
