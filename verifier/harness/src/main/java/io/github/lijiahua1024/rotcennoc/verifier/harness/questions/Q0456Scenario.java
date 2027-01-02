package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.Registries;
import net.minecraft.data.tags.TagsProvider;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;

import java.util.concurrent.CompletableFuture;

/**
 * Q0456: {@code net/minecraft/data/tags/TagsProvider#m_6055_} (getName).
 *
 * <p>Covers {@code TagsProvider.java.patch#1.7}: appending {@code " mod id " + this.modId} to
 * {@code TagsProvider#getName()}. Note that constructing {@code TagsProvider} requires a
 * non-null {@code PackOutput}, whose only constructor takes {@code java.nio.file.Path}.
 */
public final class Q0456Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0456";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        String outcome = "ok";
        String name = "";
        try {
            TagsProvider<Block> provider = new TagsProvider<>(
                    null,
                    Registries.BLOCK,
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
        ctx.recordReturn("TagsProvider.getName", out);
    }
}
