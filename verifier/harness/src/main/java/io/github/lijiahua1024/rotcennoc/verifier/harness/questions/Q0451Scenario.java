package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.Registries;
import net.minecraft.data.PackOutput;
import net.minecraft.data.tags.TagsProvider;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraftforge.common.data.ExistingFileHelper;

import java.util.concurrent.CompletableFuture;

/**
 * Q0451: {@code net/minecraft/data/tags/TagsProvider#<init>(PackOutput, ResourceKey, CompletableFuture)}.
 *
 * <p>Covers {@code TagsProvider.java.patch#1.3}: delegating the 3-arg constructor to the
 * Forge-added 5-arg constructor taking {@code modId} and {@code ExistingFileHelper}. Passes
 * {@code null} for {@link PackOutput} to avoid referencing forbidden {@code java.nio.file.Path}.
 */
public final class Q0451Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0451";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        CompletableFuture<HolderLookup.Provider> lookupFuture =
                CompletableFuture.completedFuture(server.registryAccess());

        // Exercise the 3-arg constructor for method coverage.
        boolean threeArgConstructed = false;
        boolean threeArgThrewNpe = false;
        try {
            new TagsProvider<Block>((PackOutput) null, Registries.BLOCK, lookupFuture) {
                @Override
                protected void addTags(HolderLookup.Provider provider) {
                }
            };
            threeArgConstructed = true;
        } catch (NullPointerException expected) {
            threeArgThrewNpe = true;
        }
        recordResult(ctx, "three_arg_null_output", threeArgConstructed, threeArgThrewNpe);

        // Exercise the Forge-added 5-arg constructor; reverting #1.3 removes it (NoSuchMethodError).
        boolean fiveArgConstructed = false;
        boolean fiveArgThrewNpe = false;
        try {
            new TagsProvider<Block>((PackOutput) null, Registries.BLOCK, lookupFuture,
                    "rotcennoc_testmod", (ExistingFileHelper) null) {
                @Override
                protected void addTags(HolderLookup.Provider provider) {
                }
            };
            fiveArgConstructed = true;
        } catch (NullPointerException expected) {
            fiveArgThrewNpe = true;
        }
        recordResult(ctx, "five_arg_null_output", fiveArgConstructed, fiveArgThrewNpe);
    }

    private static void recordResult(ScenarioContext ctx, String caseName, boolean constructed, boolean threwNpe) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("constructed", constructed);
        out.addProperty("threwNpe", threwNpe);
        ctx.recordReturn("TagsProvider.<init>", out);
    }
}
