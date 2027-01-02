package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.HolderLookup;
import net.minecraft.data.PackOutput;
import net.minecraft.data.tags.BannerPatternTagsProvider;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraftforge.common.data.ExistingFileHelper;

import java.util.concurrent.CompletableFuture;

/**
 * Q0433: {@code net/minecraft/data/tags/BannerPatternTagsProvider#<init>(PackOutput, CompletableFuture)}.
 *
 * <p>Covers {@code BannerPatternTagsProvider.java.patch#1.2}: the added 4-arg constructor taking
 * {@code modId} and {@code ExistingFileHelper}. Passes {@code null} for {@link PackOutput} to
 * avoid referencing forbidden {@code java.nio.file.Path}.
 */
public final class Q0433Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0433";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        CompletableFuture<HolderLookup.Provider> lookupFuture =
                CompletableFuture.completedFuture(server.registryAccess());

        // Exercise the 2-arg vanilla constructor for method coverage.
        boolean twoArgThrewNpe = false;
        boolean twoArgConstructed = false;
        try {
            new BannerPatternTagsProvider(null, lookupFuture);
            twoArgConstructed = true;
        } catch (NullPointerException expected) {
            twoArgThrewNpe = true;
        }
        recordResult(ctx, "two_arg_null_output", twoArgConstructed, twoArgThrewNpe);

        // Exercise the Forge-added 4-arg constructor; reverting #1.2 removes this constructor (NoSuchMethodError).
        boolean fourArgThrewNpe = false;
        boolean fourArgConstructed = false;
        try {
            new BannerPatternTagsProvider(null, lookupFuture, "rotcennoc_testmod", (ExistingFileHelper) null);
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
        ctx.recordReturn("BannerPatternTagsProvider.<init>", out);
    }
}
