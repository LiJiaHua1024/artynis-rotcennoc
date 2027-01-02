package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.data.tags.DamageTypeTagsProvider;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;

import java.util.concurrent.CompletableFuture;

/**
 * Q0436: {@code net/minecraft/data/tags/DamageTypeTagsProvider#<init>}.
 *
 * <p>Covers {@code DamageTypeTagsProvider.java.patch#1.2}: Forge modId/ExistingFileHelper
 * constructor overload. Note that {@code PackOutput} only accepts {@code java.nio.file.Path},
 * which is disallowed by {@code scenario-forbidden-calls.json}.
 */
public final class Q0436Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0436";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        String outcome = "ok";
        String name = "";
        try {
            DamageTypeTagsProvider provider = new DamageTypeTagsProvider(
                    null,
                    CompletableFuture.completedFuture(null)
            );
            name = provider.getName();
        } catch (Exception e) {
            outcome = "exception:" + e.getClass().getSimpleName();
        }
        JsonObject out = new JsonObject();
        out.addProperty("outcome", outcome);
        out.addProperty("name", name);
        ctx.recordReturn("DamageTypeTagsProvider.init", out);
    }
}
