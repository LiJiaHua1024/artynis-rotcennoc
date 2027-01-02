package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.DataPackConfig;

import java.util.List;

/**
 * Q1145: {@code net/minecraft/world/level/DataPackConfig#<init>}.
 *
 * <p>Covers {@code patches/net/minecraft/world/level/DataPackConfig.java.patch#1.1}:
 * stores {@code enabled} in a mutable {@code ArrayList} instead of an immutable {@code ImmutableList}.
 */
public final class Q1145Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q1145";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        DataPackConfig config = new DataPackConfig(List.of("vanilla"), List.of("disabled_pack"));
        boolean mutated;
        try {
            config.getEnabled().add("mod_pack");
            mutated = true;
        } catch (UnsupportedOperationException e) {
            mutated = false;
        }
        JsonObject out = new JsonObject();
        out.addProperty("mutated", mutated);
        out.add("enabled", toArray(config.getEnabled()));
        out.add("disabled", toArray(config.getDisabled()));
        ctx.recordReturn("DataPackConfig.init", out);
    }

    private static JsonArray toArray(List<String> items) {
        JsonArray arr = new JsonArray();
        for (String item : items) {
            arr.add(item);
        }
        return arr;
    }
}
