package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import io.netty.buffer.Unpooled;
import net.minecraft.network.ConnectionProtocol;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.handshake.ClientIntentionPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraftforge.network.NetworkConstants;

/**
 * Q0486: {@code net/minecraft/network/protocol/handshake/ClientIntentionPacket#write}.
 *
 * <p>Covers {@code ClientIntentionPacket.java.patch#2.3}: appending
 * {@code "\0" + NetworkConstants.NETVERSION + "\0"} to the serialized host name.
 */
public final class Q0486Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0486";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ClientIntentionPacket packet = new ClientIntentionPacket("example.local", 25565, ConnectionProtocol.LOGIN);
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        try {
            packet.write(buf);
            int protocol = buf.readVarInt();
            String writtenHost = buf.readUtf(255);
            int port = buf.readUnsignedShort();
            int nextState = buf.readVarInt();

            String expectedSuffix = "\0" + NetworkConstants.NETVERSION + "\0";
            JsonObject out = new JsonObject();
            out.addProperty("protocolMatches", protocol == packet.getProtocolVersion());
            out.addProperty("hasFmlMarker", writtenHost.endsWith(expectedSuffix));
            out.addProperty("hasNullByte", writtenHost.indexOf('\0') >= 0);
            out.addProperty("rawLength", writtenHost.length());
            out.addProperty("port", port);
            out.addProperty("nextStateMatches", nextState == ConnectionProtocol.LOGIN.getId());
            ctx.recordReturn("ClientIntentionPacket.write", out);
        } finally {
            buf.release();
        }
    }
}
