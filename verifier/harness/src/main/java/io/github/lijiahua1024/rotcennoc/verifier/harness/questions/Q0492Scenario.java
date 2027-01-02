package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.status.ClientboundStatusResponsePacket;
import net.minecraft.network.protocol.status.ServerStatus;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;

import java.util.Optional;

/**
 * Question Q0492:
 * {@code net/minecraft/network/protocol/status/ClientboundStatusResponsePacket#m_5779_} (write).
 *
 * <p>Covers {@code patches/net/minecraft/network/protocol/status/ClientboundStatusResponsePacket.java.patch#1.2}:
 * {@code if (cachedStatus != null) buf.writeUtf(cachedStatus); else buf.writeJsonWithCodec(ServerStatus.CODEC, status);}
 * exercising both non-null cachedStatus and null cachedStatus branches.
 */
public final class Q0492Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0492";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ServerStatus status = new ServerStatus(
                Component.literal("q0492_live_status"),
                Optional.empty(),
                Optional.empty(),
                Optional.empty(),
                false,
                Optional.empty());

        // Case 1 (taken branch): cachedStatus != null writes the cached string verbatim.
        ClientboundStatusResponsePacket cachedPacket = new ClientboundStatusResponsePacket(
                status, "{\"description\":{\"text\":\"q0492_cached_status\"}}");
        recordWrite(ctx, "cached_non_null", cachedPacket);

        // Case 2 (notTaken branch): cachedStatus == null encodes ServerStatus via CODEC.
        ClientboundStatusResponsePacket livePacket = new ClientboundStatusResponsePacket(status);
        recordWrite(ctx, "cached_null", livePacket);
    }

    private static void recordWrite(ScenarioContext ctx, String caseName, ClientboundStatusResponsePacket packet) {
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        try {
            packet.write(buf);
            String written = buf.readUtf();
            JsonObject out = new JsonObject();
            out.addProperty("case", caseName);
            out.addProperty("writtenUtf", written);
            out.addProperty("readableAfterUtf", buf.readableBytes());
            ctx.recordReturn("ClientboundStatusResponsePacket.write", out);
        } finally {
            buf.release();
        }
    }
}
