package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.HolderLookup;
import net.minecraft.data.tags.ItemTagsProvider;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;

import java.util.concurrent.CompletableFuture;

/**
 * Q0447: {@code net/minecraft/data/tags/ItemTagsProvider#<init>}.
 *
 * <p>Covers {@code ItemTagsProvider.java.patch#1.5}: Forge modId/ExistingFileHelper constructor
 * overload. Note that {@code PackOutput} only accepts {@code java.nio.file.Path}, which is
 * disallowed by {@code scenario-forbidden-calls.json}.
 */
public final class Q0447Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0447";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        String outcome = "ok";
        String name = "";
        try {
            ItemTagsProvider provider = new ItemTagsProvider(
                    null,
                    CompletableFuture.completedFuture(null),
                    CompletableFuture.completedFuture(null),
                    CompletableFuture.completedFuture(null)
            ) {
                @Override
                protected void addTags(HolderLookup.Provider lookup) {
                }
            };
            name = provider.getName();
        } catch (Exception e) {
            outcome = "exception:" + e.getClass().getSimpleName();
        }
        JsonObject out = new JsonObject();
        out.addProperty("outcome", outcome);
        out.addProperty("name", name);
        ctx.recordReturn("ItemTagsProvider.init", out);
    }
}
