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
 * Q0470: {@code net/minecraft/nbt/NbtIo#readUnnamedTag}.
 *
 * <p>Covers both Forge edits in {@code NbtIo.java.patch}:
 * <ul>
 *   <li>#1.1: {@code accounter.accountBits(1);} for every tag type byte read</li>
 *   <li>#1.2: {@code accounter.readUTF(input.readUTF()); accounter.accountBits(4);} for tag names</li>
 * </ul>
 * Exercised via {@link FriendlyByteBuf#readNbt(NbtAccounter)} without referencing {@code java.io.*}.
 */
public final class Q0470Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0470";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        CompoundTag empty = new CompoundTag();
        recordMinLimit(ctx, "empty_compound", empty, 128);

        CompoundTag named = new CompoundTag();
        named.putInt("q0470_long_key_name", 42);
        recordMinLimit(ctx, "long_key_int", named, 512);

        CompoundTag nested = new CompoundTag();
        CompoundTag inner = new CompoundTag();
        inner.putString("inner_key", "inner_value");
        nested.put("child", inner);
        recordMinLimit(ctx, "nested_string", nested, 1024);
    }

    private static void recordMinLimit(ScenarioContext ctx, String caseName, CompoundTag sample, int maxLimit) {
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        try {
            buf.writeNbt(sample);
            int minPassingLimit = -1;
            long minUsage = -1L;
            for (int limit = 0; limit <= maxLimit; limit++) {
                buf.readerIndex(0);
                NbtAccounter accounter = new NbtAccounter(limit);
                try {
                    CompoundTag read = buf.readNbt(accounter);
                    if (read != null) {
                        minPassingLimit = limit;
                        minUsage = accounter.getUsage();
                        break;
                    }
                } catch (RuntimeException ignored) {
                    // Expected while probing below exact byte quota.
                }
            }
            buf.readerIndex(0);
            NbtAccounter generous = new NbtAccounter(2048L);
            CompoundTag decoded = buf.readNbt(generous);

            JsonObject out = new JsonObject();
            out.addProperty("case", caseName);
            out.addProperty("minPassingLimit", minPassingLimit);
            out.addProperty("minUsage", minUsage);
            out.addProperty("generousUsage", generous.getUsage());
            out.addProperty("roundTripEqual", sample.equals(decoded));
            ctx.recordReturn("NbtIo.readUnnamedTag", out);
        } finally {
            buf.release();
        }
    }
}
