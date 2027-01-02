package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.data.tags.PaintingVariantTagsProvider;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;

import java.util.concurrent.CompletableFuture;

/**
 * Q0448: {@code net/minecraft/data/tags/PaintingVariantTagsProvider#<init>}.
 *
 * <p>Covers {@code PaintingVariantTagsProvider.java.patch#1.2}: added modId/ExistingFileHelper
 * constructor overload. Note that {@code PackOutput} only accepts {@code java.nio.file.Path},
 * which is disallowed by {@code scenario-forbidden-calls.json}, so null is passed to probe
 * whether the constructor difference is observable under the scenario sandbox.
 */
public final class Q0448Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0448";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        String outcome = "ok";
        String name = "";
        try {
            PaintingVariantTagsProvider provider = new PaintingVariantTagsProvider(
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
        ctx.recordReturn("PaintingVariantTagsProvider.init", out);
    }
}
