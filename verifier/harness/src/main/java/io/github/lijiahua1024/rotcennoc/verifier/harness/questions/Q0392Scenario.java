package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;

import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;

/**
 * Q0392: {@code net/minecraft/commands/SharedSuggestionProvider#m_82944_} (filterResources).
 *
 * <p>Covers {@code patches/net/minecraft/commands/SharedSuggestionProvider.java.patch#1.1}:
 * removes the {@code minecraft} namespace restriction when matching resource paths.
 */
public final class Q0392Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0392";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        List<ResourceLocation> candidates = List.of(
                new ResourceLocation("modid", "foo_bar"),
                new ResourceLocation("minecraft", "foo_baz"),
                new ResourceLocation("foo_ns", "other"),
                new ResourceLocation("modid", "bar_baz")
        );

        runCase(ctx, "path_match_no_colon", candidates, "foo");
        runCase(ctx, "namespace_and_path_colon", candidates, "modid:foo");
    }

    private static void runCase(ScenarioContext ctx, String caseName, List<ResourceLocation> candidates, String input) {
        Set<String> matched = new TreeSet<>();
        SharedSuggestionProvider.filterResources(candidates, input, Function.identity(),
                rl -> matched.add(rl.toString()));

        JsonArray arr = new JsonArray();
        for (String s : matched) {
            arr.add(s);
        }
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("input", input);
        out.add("matched", arr);
        ctx.recordReturn("SharedSuggestionProvider.filterResources", out);
    }
}
