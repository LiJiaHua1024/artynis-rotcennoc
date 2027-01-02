package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.data.loot.BlockLootSubProvider;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.flag.FeatureFlags;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;

/**
 * Q0423: {@code net/minecraft/data/loot/BlockLootSubProvider#generate(BiConsumer)}.
 *
 * <p>Covers {@code BlockLootSubProvider.java.patch#1.2}: iterating {@code getKnownBlocks()}
 * instead of {@code BuiltInRegistries.BLOCK}.
 */
public final class Q0423Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0423";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        BlockLootSubProvider twoBlocks = new BlockLootSubProvider(Set.of(), FeatureFlags.REGISTRY.allFlags()) {
            @Override
            protected void generate() {
                // Invoke the Forge-added base getKnownBlocks() method for coverage.
                boolean foundStone = false;
                for (Block b : super.getKnownBlocks()) {
                    if (b == Blocks.STONE) {
                        foundStone = true;
                        break;
                    }
                }
                JsonObject base = new JsonObject();
                base.addProperty("case", "base_known_blocks");
                base.addProperty("containsStone", foundStone);
                ctx.recordReturn("BlockLootSubProvider.getKnownBlocks", base);
                this.dropSelf(Blocks.STONE);
                this.dropSelf(Blocks.DIRT);
            }

            @Override
            protected Iterable<Block> getKnownBlocks() {
                return List.of(Blocks.STONE, Blocks.DIRT);
            }
        };
        recordGenerated(ctx, "stone_and_dirt", twoBlocks);

        BlockLootSubProvider singleBlock = new BlockLootSubProvider(Set.of(), FeatureFlags.REGISTRY.allFlags()) {
            @Override
            protected void generate() {
                this.dropSelf(Blocks.OAK_PLANKS);
            }

            @Override
            protected Iterable<Block> getKnownBlocks() {
                return List.of(Blocks.OAK_PLANKS);
            }
        };
        recordGenerated(ctx, "oak_planks_only", singleBlock);
    }

    private static void recordGenerated(ScenarioContext ctx, String caseName, BlockLootSubProvider provider) {
        List<String> ids = new ArrayList<>();
        provider.generate((ResourceLocation id, net.minecraft.world.level.storage.loot.LootTable.Builder builder) ->
                ids.add(id.toString()));
        Collections.sort(ids);

        JsonArray arr = new JsonArray();
        for (String id : ids) {
            arr.add(id);
        }
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("count", ids.size());
        out.add("tables", arr);
        ctx.recordReturn("BlockLootSubProvider.generate", out);
    }
}
