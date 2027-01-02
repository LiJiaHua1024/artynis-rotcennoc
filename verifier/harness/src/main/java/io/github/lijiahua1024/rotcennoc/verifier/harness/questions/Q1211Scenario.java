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
import net.minecraft.world.level.block.ChorusPlantBlock;
import net.minecraft.world.level.block.PipeBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.common.Tags;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Q1211: {@code net/minecraft/world/level/block/ChorusPlantBlock#m_51710_} (getStateForPlacement).
 *
 * <p>Covers {@code patches/net/minecraft/world/level/block/ChorusPlantBlock.java.patch#1.1}:
 * {@code || blockstate.is(Tags.Blocks.CHORUS_ADDITIONALLY_GROWS_ON)} on the DOWN connection check.
 */
public final class Q1211Scenario implements QuestionScenario {
    private static final BlockPos TARGET_POS = QuestionArena.ORIGIN.above();
    private static final BlockPos BELOW_POS = QuestionArena.ORIGIN;

    @Override
    public String questionId() {
        return "Q1211";
    }

    @SuppressWarnings("unchecked")
    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        QuestionArena.clearArena(level);
        ChorusPlantBlock chorusPlant = (ChorusPlantBlock) Blocks.CHORUS_PLANT;
        MappedRegistry<Block> blockRegistry = (MappedRegistry<Block>) (Object) BuiltInRegistries.BLOCK;

        Map<TagKey<Block>, List<Holder<Block>>> originalTags = snapshotTags(blockRegistry);
        try {
            // Case 1: without tag, cobblestone below does not connect DOWN.
            recordCase(level, chorusPlant, "cobblestone_untagged", Blocks.COBBLESTONE.defaultBlockState(), ctx);
            recordCase(level, chorusPlant, "end_stone", Blocks.END_STONE.defaultBlockState(), ctx);
            recordCase(level, chorusPlant, "chorus_flower", Blocks.CHORUS_FLOWER.defaultBlockState(), ctx);
            recordCase(level, chorusPlant, "chorus_plant", Blocks.CHORUS_PLANT.defaultBlockState(), ctx);

            // Case 2: bind cobblestone into forge:chorus_additionally_grows_on -> Forge connects DOWN, vanilla does not.
            Map<TagKey<Block>, List<Holder<Block>>> updatedTags = copyTags(originalTags);
            List<Holder<Block>> chorusHolders = updatedTags.computeIfAbsent(
                    Tags.Blocks.CHORUS_ADDITIONALLY_GROWS_ON, k -> new ArrayList<>());
            Holder<Block> cobbleHolder = blockRegistry.wrapAsHolder(Blocks.COBBLESTONE);
            if (!chorusHolders.contains(cobbleHolder)) {
                chorusHolders.add(cobbleHolder);
            }
            blockRegistry.bindTags(updatedTags);
            recordCase(level, chorusPlant, "cobblestone_tagged", Blocks.COBBLESTONE.defaultBlockState(), ctx);
        } finally {
            blockRegistry.bindTags(originalTags);
            level.setBlock(BELOW_POS, Blocks.AIR.defaultBlockState(), 3);
            QuestionArena.clearArena(level);
        }
    }

    private static void recordCase(ServerLevel level, ChorusPlantBlock chorusPlant, String caseName,
                                   BlockState belowState, ScenarioContext ctx) {
        level.setBlock(BELOW_POS, belowState, 3);
        BlockState placement = chorusPlant.getStateForPlacement(level, TARGET_POS);
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("down", placement.getValue(PipeBlock.DOWN));
        out.addProperty("up", placement.getValue(PipeBlock.UP));
        out.addProperty("north", placement.getValue(PipeBlock.NORTH));
        out.addProperty("east", placement.getValue(PipeBlock.EAST));
        out.addProperty("south", placement.getValue(PipeBlock.SOUTH));
        out.addProperty("west", placement.getValue(PipeBlock.WEST));
        ctx.recordReturn("ChorusPlantBlock.getStateForPlacement", out);
    }

    private static Map<TagKey<Block>, List<Holder<Block>>> snapshotTags(MappedRegistry<Block> registry) {
        Map<TagKey<Block>, List<Holder<Block>>> map = new HashMap<>();
        registry.getTags().forEach(pair -> {
            List<Holder<Block>> list = new ArrayList<>();
            pair.getSecond().forEach(list::add);
            map.put(pair.getFirst(), list);
        });
        return map;
    }

    private static Map<TagKey<Block>, List<Holder<Block>>> copyTags(Map<TagKey<Block>, List<Holder<Block>>> src) {
        Map<TagKey<Block>, List<Holder<Block>>> copy = new HashMap<>();
        for (Map.Entry<TagKey<Block>, List<Holder<Block>>> entry : src.entrySet()) {
            copy.put(entry.getKey(), new ArrayList<>(entry.getValue()));
        }
        return copy;
    }
}
