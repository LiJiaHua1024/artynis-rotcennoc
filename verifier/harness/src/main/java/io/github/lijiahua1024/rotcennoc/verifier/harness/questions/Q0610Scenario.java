package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.login.ServerboundHelloPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.network.ServerLoginPacketListenerImpl;

import java.util.Optional;
import java.util.UUID;

/**
 * Q0610: {@code net/minecraft/server/network/ServerLoginPacketListenerImpl#m_10056_} (getUserName).
 *
 * <p>Covers {@code ServerLoginPacketListenerImpl.java.patch#2.1}: formatting the remote address via
 * {@code DualStackUtils.getAddressString(connection.getRemoteAddress())}. Note that
 * {@code java.net.SocketAddress} is disallowed by {@code scenario-forbidden-calls.json}, so a
 * {@link Connection} with {@code null} address is used.
 */
public final class Q0610Scenario implements QuestionScenario {
    private static final UUID PROFILE_UUID = UUID.fromString("00000000-0000-4000-8000-000000000610");

    @Override
    public String questionId() {
        return "Q0610";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Connection conn = new Connection(PacketFlow.SERVERBOUND) {
            @Override
            public boolean isMemoryConnection() {
                return true;
            }
        };
        ServerLoginPacketListenerImpl handler = new ServerLoginPacketListenerImpl(server, conn);

        String withoutProfile = handler.getUserName();
        handler.handleHello(new ServerboundHelloPacket("Q0610User", Optional.of(PROFILE_UUID)));
        String withProfile = handler.getUserName();

        JsonObject out = new JsonObject();
        out.addProperty("withoutProfile", withoutProfile);
        out.addProperty("withProfile", withProfile);
        ctx.recordReturn("ServerLoginPacketListenerImpl.getUserName", out);
    }
}
