package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.HolderLookup;
import net.minecraft.data.tags.WorldPresetTagsProvider;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraftforge.common.data.ExistingFileHelper;

import java.util.concurrent.CompletableFuture;

/**
 * Q0458: {@code net/minecraft/data/tags/WorldPresetTagsProvider#<init>(PackOutput, CompletableFuture)}.
 *
 * <p>Covers {@code WorldPresetTagsProvider.java.patch#1.2}: the Forge-added 4-arg constructor taking
 * {@code modId} and {@code ExistingFileHelper}. Passes {@code null} for {@code PackOutput} to avoid
 * referencing forbidden {@code java.nio.file.Path}.
 */
public final class Q0458Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0458";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        CompletableFuture<HolderLookup.Provider> lookupFuture =
                CompletableFuture.completedFuture(server.registryAccess());

        boolean twoArgThrewNpe = false;
        boolean twoArgConstructed = false;
        try {
            new WorldPresetTagsProvider(null, lookupFuture);
            twoArgConstructed = true;
        } catch (NullPointerException expected) {
            twoArgThrewNpe = true;
        }
        recordResult(ctx, "two_arg_null_output", twoArgConstructed, twoArgThrewNpe);

        boolean fourArgThrewNpe = false;
        boolean fourArgConstructed = false;
        try {
            new WorldPresetTagsProvider(null, lookupFuture, "rotcennoc_testmod", (ExistingFileHelper) null);
            fourArgConstructed = true;
        } catch (NullPointerException expected) {
            fourArgThrewNpe = true;
        }
        recordResult(ctx, "four_arg_null_output", fourArgConstructed, fourArgThrewNpe);
    }

    private static void recordResult(ScenarioContext ctx, String caseName, boolean constructed, boolean threwNpe) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("constructed", constructed);
        out.addProperty("threwNpe", threwNpe);
        ctx.recordReturn("WorldPresetTagsProvider.<init>", out);
    }
}
