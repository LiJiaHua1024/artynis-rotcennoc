package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.login.ClientboundCustomQueryPacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;

import java.util.ArrayList;
import java.util.List;

/**
 * Q0487: {@code net/minecraft/network/protocol/login/ClientboundCustomQueryPacket#m_5779_} (write).
 *
 * <p>Covers {@code patches/net/minecraft/network/protocol/login/ClientboundCustomQueryPacket.java.patch#2.1}:
 * calling {@code this.data.slice()} instead of {@code this.data.copy()}.
 */
public final class Q0487Scenario implements QuestionScenario {
    private static final ResourceLocation CHANNEL = new ResourceLocation(TestMod.MOD_ID, "q0487_query");

    @Override
    public String questionId() {
        return "Q0487";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        List<String> ops = new ArrayList<>();
        ByteBuf raw = Unpooled.buffer();
        FriendlyByteBuf payload = new FriendlyByteBuf(raw) {
            @Override
            public ByteBuf slice() {
                ops.add("slice");
                return super.slice();
            }

            @Override
            public ByteBuf copy() {
                ops.add("copy");
                return super.copy();
            }
        };
        FriendlyByteBuf out1 = new FriendlyByteBuf(Unpooled.buffer());
        FriendlyByteBuf out2 = new FriendlyByteBuf(Unpooled.buffer());
        try {
            payload.writeInt(0x13572468);
            ClientboundCustomQueryPacket packet = new ClientboundCustomQueryPacket(7, CHANNEL, payload);
            packet.write(out1);
            packet.write(out2);

            int id1 = out1.readVarInt();
            String ch1 = out1.readResourceLocation().toString();
            int val1 = out1.readInt();

            int id2 = out2.readVarInt();
            String ch2 = out2.readResourceLocation().toString();
            int val2 = out2.readInt();

            JsonObject out = new JsonObject();
            JsonArray opsArr = new JsonArray();
            for (String op : ops) {
                opsArr.add(op);
            }
            out.add("ops", opsArr);
            out.addProperty("id1", id1);
            out.addProperty("ch1", ch1);
            out.addProperty("val1", val1);
            out.addProperty("id2", id2);
            out.addProperty("ch2", ch2);
            out.addProperty("val2", val2);
            out.addProperty("remainingReadable", payload.readableBytes());
            ctx.recordReturn("ClientboundCustomQueryPacket.write", out);
        } finally {
            out1.release();
            out2.release();
            raw.release();
        }
    }
}
