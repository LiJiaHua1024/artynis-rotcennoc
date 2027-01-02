package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.game.ClientboundCustomPayloadPacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;

/**
 * Q0480: {@code net/minecraft/network/protocol/game/ClientboundCustomPayloadPacket#m_5779_} (write).
 *
 * <p>Covers {@code patches/net/minecraft/network/protocol/game/ClientboundCustomPayloadPacket.java.patch#4.2}:
 * {@code buf.writeBytes(this.data.slice());} instead of {@code this.data.copy()}.
 */
public final class Q0480Scenario implements QuestionScenario {
    private static final ResourceLocation CHANNEL_ID =
            new ResourceLocation(TestMod.MOD_ID, "q0480_slice_check");

    @Override
    public String questionId() {
        return "Q0480";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        FriendlyByteBuf backing = new FriendlyByteBuf(Unpooled.buffer());
        FriendlyByteBuf capture = new FriendlyByteBuf(Unpooled.buffer()) {
            @Override
            public ByteBuf writeBytes(ByteBuf src) {
                if (src.isReadable()) {
                    src.setByte(src.readerIndex(), (byte) 0x5A);
                }
                return super.writeBytes(src);
            }
        };
        FriendlyByteBuf secondWrite = new FriendlyByteBuf(Unpooled.buffer());
        try {
            backing.writeBytes(new byte[]{0x11, 0x22, 0x33});
            ClientboundCustomPayloadPacket packet = new ClientboundCustomPayloadPacket(CHANNEL_ID, backing);

            // Forge uses data.slice() (shares backing storage with backing); vanilla uses data.copy() (isolated copy).
            packet.write(capture);
            byte firstByteAfterWrite = backing.getByte(0);
            int readerIndexAfterFirst = backing.readerIndex();

            ResourceLocation writtenId = capture.readResourceLocation();
            byte[] firstBytes = new byte[capture.readableBytes()];
            capture.readBytes(firstBytes);

            packet.write(secondWrite);
            ResourceLocation secondId = secondWrite.readResourceLocation();
            byte[] secondBytes = new byte[secondWrite.readableBytes()];
            secondWrite.readBytes(secondBytes);

            JsonObject out = new JsonObject();
            out.addProperty("writtenId", writtenId.toString());
            out.addProperty("secondId", secondId.toString());
            out.addProperty("backingMutatedBySlice", firstByteAfterWrite == (byte) 0x5A);
            out.addProperty("backingFirstByte", firstByteAfterWrite & 0xFF);
            out.addProperty("readerIndexAfterFirst", readerIndexAfterFirst);
            out.addProperty("firstLen", firstBytes.length);
            out.addProperty("secondLen", secondBytes.length);
            out.addProperty("secondFirstByte", secondBytes.length > 0 ? (secondBytes[0] & 0xFF) : -1);
            ctx.recordReturn("ClientboundCustomPayloadPacket.write", out);
        } finally {
            if (secondWrite.refCnt() > 0) {
                secondWrite.release();
            }
            if (capture.refCnt() > 0) {
                capture.release();
            }
            if (backing.refCnt() > 0) {
                backing.release();
            }
        }
    }
}
