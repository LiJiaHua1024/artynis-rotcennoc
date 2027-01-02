package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import io.netty.buffer.Unpooled;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;

import java.util.ArrayList;
import java.util.List;

/**
 * Q0469: {@code net/minecraft/nbt/CompoundTag#m_128432_} (readNamedTagName).
 *
 * <p>Covers {@code CompoundTag.java.patch#3.2}: calling
 * {@code accounter.readUTF(input.readUTF())} instead of {@code input.readUTF()}.
 */
public final class Q0469Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0469";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        CompoundTag src = new CompoundTag();
        src.putInt("alpha", 1);
        src.putString("beta", "ok");

        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        try {
            buf.writeNbt(src);
            List<String> seenKeys = new ArrayList<>();
            NbtAccounter accounter = new NbtAccounter(4096L) {
                @Override
                public String readUTF(String data) {
                    seenKeys.add(data);
                    return super.readUTF(data);
                }
            };
            CompoundTag decoded = buf.readNbt(accounter);
            JsonArray arr = new JsonArray();
            for (String k : seenKeys) {
                arr.add(k);
            }
            JsonObject out = new JsonObject();
            out.addProperty("readUtfCalls", seenKeys.size());
            out.add("seenKeys", arr);
            out.addProperty("decodedAlpha", decoded != null ? decoded.getInt("alpha") : -1);
            out.addProperty("decodedBeta", decoded != null ? decoded.getString("beta") : "");
            ctx.recordReturn("CompoundTag.readNamedTagName", out);
        } finally {
            buf.release();
        }
    }
}
