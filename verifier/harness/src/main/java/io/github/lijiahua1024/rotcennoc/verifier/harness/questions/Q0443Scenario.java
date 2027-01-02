package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.data.tags.IntrinsicHolderTagsProvider;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Item;

import java.util.concurrent.CompletableFuture;

/**
 * Q0443: {@code net/minecraft/data/tags/IntrinsicHolderTagsProvider#<init>} (4-arg constructor).
 *
 * <p>Covers {@code patches/net/minecraft/data/tags/IntrinsicHolderTagsProvider.java.patch#1.2}.
 * Note: {@code PackOutput} only accepts {@code java.nio.file.Path}, which is disallowed in scenario classes.
 */
public final class Q0443Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0443";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        IntrinsicHolderTagsProvider<Item> provider = new IntrinsicHolderTagsProvider<>(
                null,
                Registries.ITEM,
                CompletableFuture.<HolderLookup.Provider>completedFuture(null),
                item -> BuiltInRegistries.ITEM.getResourceKey(item).orElseThrow()
        ) {
            @Override
            protected void addTags(HolderLookup.Provider lookup) {
            }
        };
        JsonObject out = new JsonObject();
        out.addProperty("name", provider.getName());
        ctx.recordReturn("IntrinsicHolderTagsProvider.<init>", out);
    }
}
