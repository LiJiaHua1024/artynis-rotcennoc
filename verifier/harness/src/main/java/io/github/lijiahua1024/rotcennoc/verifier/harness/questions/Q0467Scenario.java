package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;

/**
 * Q0467: {@code net/minecraft/nbt/CompoundTag#m_128365_} (put).
 *
 * <p>Covers {@code CompoundTag.java.patch#2.1}: throwing {@link IllegalArgumentException} when
 * putting a {@code null} {@link Tag} value.
 */
public final class Q0467Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0467";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        CompoundTag tag = new CompoundTag();
        String nullOutcome = "returned_null";
        try {
            Tag prev = tag.put("bad", null);
            if (prev != null) {
                nullOutcome = "returned_non_null";
            }
        } catch (IllegalArgumentException e) {
            nullOutcome = "iae:" + e.getMessage();
        }

        Tag firstPut = tag.put("good", IntTag.valueOf(42));
        Tag secondPut = tag.put("good", IntTag.valueOf(99));

        JsonObject out = new JsonObject();
        out.addProperty("nullOutcome", nullOutcome);
        out.addProperty("containsBad", tag.contains("bad"));
        out.addProperty("firstPutNull", firstPut == null);
        out.addProperty("secondPutPrev", secondPut instanceof IntTag it ? it.getAsInt() : -1);
        out.addProperty("finalGood", tag.getInt("good"));
        ctx.recordReturn("CompoundTag.put", out);
    }
}
