package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestHooks;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import io.netty.buffer.Unpooled;
import net.minecraft.SharedConstants;
import net.minecraft.network.Connection;
import net.minecraft.network.ConnectionProtocol;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.PacketListener;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.handshake.ClientIntentionPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.network.MemoryServerHandshakePacketListenerImpl;
import net.minecraft.server.network.ServerLoginPacketListenerImpl;

/**
 * Q0602: {@code net/minecraft/server/network/MemoryServerHandshakePacketListenerImpl#m_7322_} (handleIntention).
 *
 * <p>Covers {@code patches/net/minecraft/server/network/MemoryServerHandshakePacketListenerImpl.java.patch#1.1}:
 * rejects login when {@code ServerLifecycleHooks.handleServerLogin} returns {@code false}.
 */
public final class Q0602Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0602";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        final String[] currentCase = new String[]{""};
        try (QuestionArena.TestHookScope hooks = QuestionArena.testHooks(ctx, () -> currentCase[0])) {
            // Case 1: incompatible FML2 net version -> Forge disconnects and returns early; vanilla sets login listener.
            currentCase[0] = "incompatible_fml2";
            runCase(ctx, server, currentCase[0], makePacket("localhost\0FML2\0"));

            // Case 2: compatible FML3 login -> exercises true branch.
            currentCase[0] = "fml3_login";
            runCase(ctx, server, currentCase[0], makePacket("localhost\0FML3\0"));
        }
    }

    private static ClientIntentionPacket makePacket(String hostName) {
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        buf.writeVarInt(SharedConstants.getCurrentVersion().getProtocolVersion());
        buf.writeUtf(hostName);
        buf.writeShort(25565);
        buf.writeVarInt(ConnectionProtocol.LOGIN.getId());
        return new ClientIntentionPacket(buf);
    }

    private static void runCase(ScenarioContext ctx, MinecraftServer server, String caseName, ClientIntentionPacket packet) {
        final boolean[] disconnected = new boolean[]{false};
        final boolean[] setLoginListener = new boolean[]{false};
        Connection conn = new Connection(PacketFlow.SERVERBOUND) {
            @Override
            public void send(Packet<?> p) {
                TestHooks.emit("Q0602.send", "case", caseName);
            }

            @Override
            public void disconnect(Component reason) {
                disconnected[0] = true;
                TestHooks.emit("Q0602.disconnect", "case", caseName);
            }

            @Override
            public void setProtocol(ConnectionProtocol protocol) {
                TestHooks.emit("Q0602.setProtocol", "protocol", protocol.name());
            }

            @Override
            public void setListener(PacketListener listener) {
                if (listener instanceof ServerLoginPacketListenerImpl) {
                    setLoginListener[0] = true;
                }
            }
        };
        MemoryServerHandshakePacketListenerImpl handler = new MemoryServerHandshakePacketListenerImpl(server, conn);
        handler.handleIntention(packet);

        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("disconnected", disconnected[0]);
        out.addProperty("setLoginListener", setLoginListener[0]);
        ctx.recordReturn("MemoryServerHandshakePacketListenerImpl.handleIntention", out);
    }
}
