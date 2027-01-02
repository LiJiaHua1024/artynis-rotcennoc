package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.netty.buffer.Unpooled;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.SharedConstants;
import net.minecraft.network.Connection;
import net.minecraft.network.ConnectionProtocol;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.PacketListener;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.handshake.ClientIntentionPacket;
import net.minecraft.network.protocol.status.ClientboundStatusResponsePacket;
import net.minecraft.network.protocol.status.ServerboundStatusRequestPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.network.ServerHandshakePacketListenerImpl;
import net.minecraft.server.network.ServerStatusPacketListenerImpl;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * Q0609: {@code net/minecraft/server/network/ServerHandshakePacketListenerImpl#m_7322_}
 * (handleIntention).
 *
 * <p>Covers both Forge edits in {@code ServerHandshakePacketListenerImpl.java.patch}:
 * <ul>
 *   <li>#1.1: {@code if (!ServerLifecycleHooks.handleServerLogin(packet, connection)) return;}</li>
 *   <li>#2.1: passing {@code server.getStatusJson()} to {@link ServerStatusPacketListenerImpl}</li>
 * </ul>
 */
public final class Q0609Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0609";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        int proto = SharedConstants.getCurrentVersion().getProtocolVersion();

        // Case 1 (#1.1): LOGIN with mismatched FML marker -> Forge rejects early; vanilla proceeds to LOGIN.
        runIntention(server, ctx, "login_fml_mismatch",
                new ClientIntentionPacket(proto, "localhost\0FML99\0", 25565, ConnectionProtocol.LOGIN), false);

        // Case 2 (#1.1 false edge): LOGIN with valid FML3 marker -> Forge accepts and switches to LOGIN.
        runIntention(server, ctx, "login_fml_valid",
                new ClientIntentionPacket(proto, "localhost\0FML3\0", 25565, ConnectionProtocol.LOGIN), false);

        // Case 3 (#2.1): STATUS -> request server status JSON and check presence of Forge metadata.
        runIntention(server, ctx, "status_request",
                new ClientIntentionPacket(proto, "localhost", 25565, ConnectionProtocol.STATUS), true);
    }

    private static void runIntention(MinecraftServer server, ScenarioContext ctx, String caseName,
                                     ClientIntentionPacket packet, boolean queryStatus) {
        final List<String> protocols = new ArrayList<>();
        final List<String> listeners = new ArrayList<>();
        final boolean[] disconnected = new boolean[]{false};
        final boolean[] hasForgeData = new boolean[]{false};
        final boolean[] gotStatusPacket = new boolean[]{false};
        final ServerStatusPacketListenerImpl[] capturedStatusListener = new ServerStatusPacketListenerImpl[]{null};

        Connection conn = new Connection(PacketFlow.SERVERBOUND) {
            @Override
            public boolean isConnected() {
                return true;
            }

            @Override
            public void setProtocol(ConnectionProtocol protocol) {
                protocols.add(protocol.name());
            }

            @Override
            public void setListener(PacketListener listener) {
                listeners.add(listener.getClass().getName());
                if (listener instanceof ServerStatusPacketListenerImpl statusListener) {
                    capturedStatusListener[0] = statusListener;
                }
            }

            @Override
            public void disconnect(Component reason) {
                disconnected[0] = true;
            }

            @Override
            public void send(Packet<?> pkt) {
                send(pkt, null);
            }

            @Override
            public void send(Packet<?> pkt, @Nullable PacketSendListener sendListener) {
                if (pkt instanceof ClientboundStatusResponsePacket statusPkt) {
                    gotStatusPacket[0] = true;
                    FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
                    try {
                        statusPkt.write(buf);
                        String raw = buf.readUtf();
                        JsonObject json = JsonParser.parseString(raw).getAsJsonObject();
                        hasForgeData[0] = json.has("forgeData");
                    } finally {
                        buf.release();
                    }
                }
            }
        };

        ServerHandshakePacketListenerImpl handler = new ServerHandshakePacketListenerImpl(server, conn);
        handler.handleIntention(packet);
        if (queryStatus && capturedStatusListener[0] != null) {
            capturedStatusListener[0].handleStatusRequest(new ServerboundStatusRequestPacket());
        }

        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("disconnected", disconnected[0]);
        out.addProperty("protocolCount", protocols.size());
        out.addProperty("lastProtocol", protocols.isEmpty() ? "" : protocols.get(protocols.size() - 1));
        out.addProperty("listenerCount", listeners.size());
        if (queryStatus) {
            out.addProperty("gotStatusPacket", gotStatusPacket[0]);
            out.addProperty("hasForgeData", hasForgeData[0]);
        }
        ctx.recordReturn("ServerHandshakePacketListenerImpl.handleIntention", out);
    }
}
