package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraftforge.common.Tags;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Q1210: {@code net/minecraft/world/level/block/ChorusFlowerBlock#canSurvive}.
 *
 * <p>Covers {@code ChorusFlowerBlock.java.patch#4.1}: allowing chorus flowers to survive on
 * {@link Tags.Blocks#CHORUS_ADDITIONALLY_GROWS_ON}.
 */
public final class Q1210Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q1210";
    }

    @Override
    @SuppressWarnings("unchecked")
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        BlockPos flowerPos = QuestionArena.ORIGIN.above();
        BlockPos belowPos = QuestionArena.ORIGIN;
        MappedRegistry<Block> blockReg = (MappedRegistry<Block>) BuiltInRegistries.BLOCK;

        Map<TagKey<Block>, List<Holder<Block>>> origTags = new LinkedHashMap<>();
        blockReg.getTags().forEach(pair -> origTags.put(pair.getFirst(), pair.getSecond().stream().toList()));

        Map<TagKey<Block>, List<Holder<Block>>> updatedTags = new LinkedHashMap<>(origTags);
        List<Holder<Block>> chorusBlocks = new ArrayList<>(
                updatedTags.getOrDefault(Tags.Blocks.CHORUS_ADDITIONALLY_GROWS_ON, List.of()));
        chorusBlocks.add(Blocks.DIAMOND_BLOCK.builtInRegistryHolder());
        updatedTags.put(Tags.Blocks.CHORUS_ADDITIONALLY_GROWS_ON, chorusBlocks);

        try {
            blockReg.bindTags(updatedTags);

            recordSurvive(ctx, level, flowerPos, belowPos, "tagged_diamond_block", Blocks.DIAMOND_BLOCK);
            recordSurvive(ctx, level, flowerPos, belowPos, "plain_stone", Blocks.STONE);
            recordSurvive(ctx, level, flowerPos, belowPos, "end_stone", Blocks.END_STONE);
            recordSurvive(ctx, level, flowerPos, belowPos, "chorus_plant", Blocks.CHORUS_PLANT);
            recordSurvive(ctx, level, flowerPos, belowPos, "air_isolated", Blocks.AIR);
        } finally {
            blockReg.bindTags(origTags);
            level.setBlock(belowPos, Blocks.AIR.defaultBlockState(), 3);
            level.setBlock(flowerPos, Blocks.AIR.defaultBlockState(), 3);
        }
    }

    private static void recordSurvive(ScenarioContext ctx, ServerLevel level, BlockPos flowerPos,
                                      BlockPos belowPos, String caseName, Block below) {
        level.setBlock(belowPos, below.defaultBlockState(), 3);
        boolean canSurvive = Blocks.CHORUS_FLOWER.canSurvive(
                Blocks.CHORUS_FLOWER.defaultBlockState(), level, flowerPos);
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("canSurvive", canSurvive);
        ctx.recordReturn("ChorusFlowerBlock.canSurvive", out);
    }
}
