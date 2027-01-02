package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.PipeBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.common.Tags;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Q1212: {@code net/minecraft/world/level/block/ChorusPlantBlock#m_7417_} (updateShape).
 *
 * <p>Covers {@code patches/net/minecraft/world/level/block/ChorusPlantBlock.java.patch#2.1}:
 * connects downward to blocks in {@link Tags.Blocks#CHORUS_ADDITIONALLY_GROWS_ON}.
 */
public final class Q1212Scenario implements QuestionScenario {
    private static final BlockPos PLANT_POS = QuestionArena.ORIGIN;

    @Override
    public String questionId() {
        return "Q1212";
    }

    @Override
    @SuppressWarnings("unchecked")
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        MappedRegistry<Block> blockReg = (MappedRegistry<Block>) BuiltInRegistries.BLOCK;
        Map<TagKey<Block>, List<Holder<Block>>> originalTags = snapshotTags(blockReg);
        Map<TagKey<Block>, List<Holder<Block>>> updatedTags = new LinkedHashMap<>();
        for (Map.Entry<TagKey<Block>, List<Holder<Block>>> entry : originalTags.entrySet()) {
            updatedTags.put(entry.getKey(), new ArrayList<>(entry.getValue()));
        }
        List<Holder<Block>> chorusTag = updatedTags.computeIfAbsent(
                Tags.Blocks.CHORUS_ADDITIONALLY_GROWS_ON, k -> new ArrayList<>());
        Block taggedBlock = Blocks.DIAMOND_BLOCK;
        Holder<Block> taggedHolder = taggedBlock.builtInRegistryHolder();
        if (!chorusTag.contains(taggedHolder)) {
            chorusTag.add(taggedHolder);
        }
        originalTags.putIfAbsent(Tags.Blocks.CHORUS_ADDITIONALLY_GROWS_ON, List.of());

        try {
            blockReg.bindTags(updatedTags);
            clearArea(level);

            BlockState base = Blocks.CHORUS_PLANT.defaultBlockState();

            // Case 1: DOWN neighbor is tagged in CHORUS_ADDITIONALLY_GROWS_ON -> Forge DOWN=true, vanilla DOWN=false.
            level.setBlock(PLANT_POS.below(), taggedBlock.defaultBlockState(), 3);
            level.setBlock(PLANT_POS, base, 3);
            record(ctx, "down_tagged", level, base, Direction.DOWN, taggedBlock.defaultBlockState(), PLANT_POS.below());

            // Case 2: DOWN neighbor is END_STONE -> DOWN=true.
            level.setBlock(PLANT_POS.below(), Blocks.END_STONE.defaultBlockState(), 3);
            record(ctx, "down_end_stone", level, base, Direction.DOWN, Blocks.END_STONE.defaultBlockState(), PLANT_POS.below());

            // Case 3: DOWN neighbor is untagged STONE, but NORTH holds CHORUS_PLANT on END_STONE so canSurvive stays true.
            level.setBlock(PLANT_POS.below(), Blocks.STONE.defaultBlockState(), 3);
            level.setBlock(PLANT_POS.north().below(), Blocks.END_STONE.defaultBlockState(), 3);
            level.setBlock(PLANT_POS.north(), base, 3);
            record(ctx, "down_untagged_stone", level, base, Direction.DOWN, Blocks.STONE.defaultBlockState(), PLANT_POS.below());

            // Case 4: NORTH neighbor is tagged block -> horizontal direction must remain false.
            level.setBlock(PLANT_POS.north(), taggedBlock.defaultBlockState(), 3);
            level.setBlock(PLANT_POS.below(), Blocks.END_STONE.defaultBlockState(), 3);
            record(ctx, "north_tagged", level, base, Direction.NORTH, taggedBlock.defaultBlockState(), PLANT_POS.north());

            // Case 5: NORTH neighbor is CHORUS_FLOWER -> NORTH=true.
            record(ctx, "north_chorus_flower", level, base, Direction.NORTH, Blocks.CHORUS_FLOWER.defaultBlockState(), PLANT_POS.north());

            // Case 6: NORTH neighbor is CHORUS_PLANT -> NORTH=true.
            record(ctx, "north_chorus_plant", level, base, Direction.NORTH, base, PLANT_POS.north());

            // Case 7: unsupported chorus plant -> enters !canSurvive branch.
            clearArea(level);
            level.setBlock(PLANT_POS, base, 3);
            record(ctx, "unsupported", level, base, Direction.DOWN, Blocks.AIR.defaultBlockState(), PLANT_POS.below());
        } finally {
            blockReg.bindTags(originalTags);
            clearArea(level);
        }
    }

    private static void record(ScenarioContext ctx, String caseName, ServerLevel level,
                               BlockState selfState, Direction dir, BlockState neighborState, BlockPos neighborPos) {
        BlockState result = selfState.updateShape(dir, neighborState, level, PLANT_POS, neighborPos);
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("dir", dir.getName());
        out.addProperty("connected", result.getValue(PipeBlock.PROPERTY_BY_DIRECTION.get(dir)));
        out.addProperty("state", result.toString());
        ctx.recordReturn("ChorusPlantBlock.updateShape", out);
    }

    private static void clearArea(ServerLevel level) {
        level.setBlock(PLANT_POS, Blocks.AIR.defaultBlockState(), 3);
        level.setBlock(PLANT_POS.north(), Blocks.AIR.defaultBlockState(), 3);
        level.setBlock(PLANT_POS.north().below(), Blocks.STONE.defaultBlockState(), 3);
        level.setBlock(PLANT_POS.below(), Blocks.STONE.defaultBlockState(), 3);
    }

    private static Map<TagKey<Block>, List<Holder<Block>>> snapshotTags(MappedRegistry<Block> registry) {
        Map<TagKey<Block>, List<Holder<Block>>> snapshot = new LinkedHashMap<>();
        registry.getTags().forEach(pair -> {
            List<Holder<Block>> list = new ArrayList<>();
            pair.getSecond().forEach(list::add);
            snapshot.put(pair.getFirst(), list);
        });
        return snapshot;
    }
}
