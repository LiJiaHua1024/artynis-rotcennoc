package io.github.lijiahua1024.rotcennoc.verifier.harness;

import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestNetwork;
import net.minecraft.network.Connection;
import net.minecraft.network.ConnectionProtocol;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundBundlePacket;
import net.minecraft.network.protocol.game.ClientboundContainerSetSlotPacket;
import net.minecraft.network.protocol.game.ClientboundCustomPayloadPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.jetbrains.annotations.Nullable;

/**
 * In-memory Connection + ServerGamePacketListenerImpl pair that records every outbound packet
 * sent by server code without needing a real TCP socket.
 */
public final class RecordingPacketListener extends ServerGamePacketListenerImpl {
    private final RecordingConnection recordingConnection;

    private RecordingPacketListener(MinecraftServer server, RecordingConnection connection, ServerPlayer player) {
        super(server, connection, player);
        this.recordingConnection = connection;
    }

    public static RecordingPacketListener attach(MinecraftServer server, ServerPlayer player,
                                                 ScenarioContext context, boolean recordAllPackets) {
        RecordingConnection conn = new RecordingConnection(context, recordAllPackets);
        RecordingPacketListener listener = new RecordingPacketListener(server, conn, player);
        player.connection = listener;
        return listener;
    }

    public void setRecordAllPackets(boolean recordAllPackets) {
        this.recordingConnection.recordAllPackets = recordAllPackets;
    }

    @Override
    public void send(Packet<?> packet) {
        this.recordingConnection.send(packet, null);
    }

    @Override
    public void send(Packet<?> packet, @Nullable PacketSendListener listener) {
        this.recordingConnection.send(packet, listener);
    }

    public static final class RecordingConnection extends Connection {
        private final ScenarioContext context;
        private volatile boolean recordAllPackets;

        public RecordingConnection(ScenarioContext context, boolean recordAllPackets) {
            super(PacketFlow.SERVERBOUND);
            this.context = context;
            this.recordAllPackets = recordAllPackets;
        }

        @Override
        public boolean isConnected() {
            return true;
        }

        @Override
        public void send(Packet<?> packet) {
            send(packet, null);
        }

        @Override
        public void send(Packet<?> packet, @Nullable PacketSendListener listener) {
            if (!recordAllPackets && !(packet instanceof ClientboundCustomPayloadPacket)) {
                return;
            }
            String packetId = resolvePacketIdentifier(packet);
            JsonObject data = new JsonObject();
            data.addProperty("direction", "S2C");
            data.addProperty("packetId", packetId);
            if (packet instanceof ClientboundCustomPayloadPacket custom) {
                data.addProperty("channelId", custom.getIdentifier().toString());
                if (TestNetwork.CHANNEL_ID.equals(custom.getIdentifier())) {
                    TestNetwork.PongPacket pong = TestNetwork.decodeClientboundPong(custom);
                    data.addProperty("seq", pong.seq());
                    data.addProperty("reply", pong.reply());
                } else {
                    data.add("seq", JsonNull.INSTANCE);
                    data.add("reply", JsonNull.INSTANCE);
                }
            } else if (packet instanceof ClientboundBlockUpdatePacket blockUpd) {
                data.add("pos", NbtJson.pos(blockUpd.getPos()));
                data.addProperty("state", blockUpd.getBlockState().toString());
            } else if (packet instanceof ClientboundContainerSetSlotPacket slotPkt) {
                data.addProperty("containerId", slotPkt.getContainerId());
                data.addProperty("slot", slotPkt.getSlot());
                data.add("item", NbtJson.itemStack(slotPkt.getItem()));
            }
            context.recordPacket(packetId, data);
        }

        private static String resolvePacketIdentifier(Packet<?> packet) {
            ConnectionProtocol protocol = ConnectionProtocol.getProtocolForPacket(packet);
            if (protocol != null && protocol != ConnectionProtocol.HANDSHAKING) {
                int id = protocol.getPacketId(PacketFlow.CLIENTBOUND, packet);
                if (id >= 0) {
                    return protocol.name() + ":S2C:" + id;
                }
            }
            if (packet instanceof ClientboundBundlePacket) {
                return "PLAY:S2C:BUNDLE";
            }
            return "CUSTOM:" + packet.getClass().getName();
        }
    }
}
