package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import io.netty.buffer.Unpooled;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;

/**
 * Q0468: {@code net/minecraft/nbt/CompoundTag#readNamedTagType}.
 *
 * <p>Covers {@code CompoundTag.java.patch#3.1}: {@code p_128422_.accountBytes(2);} before reading
 * the tag type byte. Exercised through {@link FriendlyByteBuf#readNbt(NbtAccounter)} without
 * referencing {@code java.io.*}.
 */
public final class Q0468Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0468";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        CompoundTag empty = new CompoundTag();
        recordMinLimit(ctx, "empty_compound", empty, 128);

        CompoundTag singleInt = new CompoundTag();
        singleInt.putInt("k", 42);
        recordMinLimit(ctx, "single_int_compound", singleInt, 256);

        CompoundTag nested = new CompoundTag();
        CompoundTag inner = new CompoundTag();
        inner.putByte("b", (byte) 7);
        nested.put("n", inner);
        recordMinLimit(ctx, "nested_compound", nested, 512);
    }

    private static void recordMinLimit(ScenarioContext ctx, String caseName, CompoundTag sample, int maxLimit) {
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        try {
            buf.writeNbt(sample);
            int minPassingLimit = -1;
            int minUsage = -1;
            for (int limit = 0; limit <= maxLimit; limit++) {
                buf.readerIndex(0);
                NbtAccounter accounter = new NbtAccounter(limit);
                try {
                    CompoundTag read = buf.readNbt(accounter);
                    if (read != null) {
                        minPassingLimit = limit;
                        minUsage = (int) accounter.getUsage();
                        break;
                    }
                } catch (RuntimeException ignored) {
                    // Quota exceeded; continue probing higher byte limits.
                }
            }
            buf.readerIndex(0);
            NbtAccounter generous = new NbtAccounter(1024L);
            CompoundTag decoded = buf.readNbt(generous);

            JsonObject out = new JsonObject();
            out.addProperty("case", caseName);
            out.addProperty("minPassingLimit", minPassingLimit);
            out.addProperty("minUsage", minUsage);
            out.addProperty("generousUsage", generous.getUsage());
            out.addProperty("roundTripEqual", sample.equals(decoded));
            ctx.recordReturn("CompoundTag.readNamedTagType", out);
        } finally {
            buf.release();
        }
    }
}
