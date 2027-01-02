package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import io.netty.buffer.Unpooled;
import net.minecraft.network.Connection;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.status.ClientboundStatusResponsePacket;
import net.minecraft.network.protocol.status.ServerStatus;
import net.minecraft.network.protocol.status.ServerboundStatusRequestPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.network.ServerStatusPacketListenerImpl;

import java.util.Optional;

/**
 * Q0616: {@code net/minecraft/server/network/ServerStatusPacketListenerImpl#handleStatusRequest}.
 *
 * <p>Covers {@code ServerStatusPacketListenerImpl.java.patch#2.1}: passing {@code this.statusCache}
 * to {@code new ClientboundStatusResponsePacket(this.status, this.statusCache)}.
 */
public final class Q0616Scenario implements QuestionScenario {
    private static final String CACHED_SENTINEL = "{\"description\":{\"text\":\"Q0616_CACHED_SENTINEL\"}}";

    @Override
    public String questionId() {
        return "Q0616";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ServerStatus status = new ServerStatus(
                Component.literal("q0616_live_status"),
                Optional.empty(),
                Optional.empty(),
                Optional.empty(),
                false,
                Optional.empty()
        );

        runCase(ctx, "with_status_cache", status, CACHED_SENTINEL, true);
        runCase(ctx, "without_status_cache", status, null, false);
    }

    private static void runCase(ScenarioContext ctx, String caseName, ServerStatus status,
                                String statusCache, boolean sendDuplicate) {
        final String[] payload = new String[]{null};
        final boolean[] disconnected = new boolean[]{false};
        final boolean[] isStatusPacket = new boolean[]{false};

        Connection connection = new Connection(PacketFlow.SERVERBOUND) {
            @Override
            public void send(Packet<?> packet) {
                send(packet, null);
            }

            @Override
            public void send(Packet<?> packet, PacketSendListener listener) {
                if (packet instanceof ClientboundStatusResponsePacket statusPacket) {
                    isStatusPacket[0] = true;
                    FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
                    try {
                        statusPacket.write(buf);
                        payload[0] = buf.readUtf();
                    } finally {
                        buf.release();
                    }
                }
            }

            @Override
            public void disconnect(Component reason) {
                disconnected[0] = true;
            }
        };

        ServerStatusPacketListenerImpl listener = statusCache != null
                ? new ServerStatusPacketListenerImpl(status, connection, statusCache)
                : new ServerStatusPacketListenerImpl(status, connection);

        listener.handleStatusRequest(new ServerboundStatusRequestPacket());
        boolean firstDisconnected = disconnected[0];

        if (sendDuplicate) {
            listener.handleStatusRequest(new ServerboundStatusRequestPacket());
        }

        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("isStatusPacket", isStatusPacket[0]);
        out.addProperty("hasSentinel", payload[0] != null && payload[0].contains("Q0616_CACHED_SENTINEL"));
        out.addProperty("hasLiveStatus", payload[0] != null && payload[0].contains("q0616_live_status"));
        out.addProperty("firstDisconnected", firstDisconnected);
        out.addProperty("afterDuplicateDisconnected", disconnected[0]);
        ctx.recordReturn("ServerStatusPacketListenerImpl.handleStatusRequest", out);
    }
}
