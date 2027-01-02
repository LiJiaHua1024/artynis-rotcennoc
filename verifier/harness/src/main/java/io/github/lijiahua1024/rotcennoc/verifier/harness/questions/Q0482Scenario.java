package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.game.ServerboundCustomPayloadPacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;

/**
 * Q0482: {@code net/minecraft/network/protocol/game/ServerboundCustomPayloadPacket#m_5779_} (write).
 *
 * <p>Covers {@code patches/net/minecraft/network/protocol/game/ServerboundCustomPayloadPacket.java.patch#2.1}:
 * {@code buf.writeBytes((ByteBuf) this.data.slice());} so writing does not advance {@code this.data.readerIndex()}.
 */
public final class Q0482Scenario implements QuestionScenario {
    private static final ResourceLocation CHANNEL_ID =
            new ResourceLocation(TestMod.MOD_ID, "q0482_slice_check");

    @Override
    public String questionId() {
        return "Q0482";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        FriendlyByteBuf payload = new FriendlyByteBuf(Unpooled.buffer());
        FriendlyByteBuf out1 = new FriendlyByteBuf(Unpooled.buffer());
        FriendlyByteBuf out2 = new FriendlyByteBuf(Unpooled.buffer());
        try {
            payload.writeBytes(new byte[]{0x10, 0x20, 0x30});
            ServerboundCustomPayloadPacket packet = new ServerboundCustomPayloadPacket(CHANNEL_ID, payload);

            packet.write(out1);
            int readerIndexAfterFirst = payload.readerIndex();
            ResourceLocation id1 = out1.readResourceLocation();
            int len1 = out1.readableBytes();

            packet.write(out2);
            int readerIndexAfterSecond = payload.readerIndex();
            ResourceLocation id2 = out2.readResourceLocation();
            int len2 = out2.readableBytes();
            byte firstByte2 = len2 > 0 ? out2.readByte() : 0;

            JsonObject out = new JsonObject();
            out.addProperty("id1", id1.toString());
            out.addProperty("id2", id2.toString());
            out.addProperty("readerIndexAfterFirst", readerIndexAfterFirst);
            out.addProperty("readerIndexAfterSecond", readerIndexAfterSecond);
            out.addProperty("len1", len1);
            out.addProperty("len2", len2);
            out.addProperty("firstByte2", firstByte2 & 0xFF);
            ctx.recordReturn("ServerboundCustomPayloadPacket.write", out);
        } finally {
            if (out2.refCnt() > 0) {
                out2.release();
            }
            if (out1.refCnt() > 0) {
                out1.release();
            }
            if (payload.refCnt() > 0) {
                payload.release();
            }
        }
    }
}
