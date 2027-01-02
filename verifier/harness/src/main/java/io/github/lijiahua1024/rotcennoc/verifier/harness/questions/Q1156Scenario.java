package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

/**
 * Q1156: {@code net/minecraft/world/level/Level#updateNeighbourForOutputSignal}.
 *
 * <p>Covers {@code Level.java.patch#15.1} (iterating {@code Direction.values()}),
 * {@code #15.2} (calling {@code onNeighborChange}), and {@code #15.3} (checking
 * {@code getWeakChanges}).
 */
public final class Q1156Scenario implements QuestionScenario {
    private static final ResourceLocation OBSERVER_BLOCK_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1156_neighbor_change");
    private static final ResourceLocation WEAK_BLOCK_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1156_weak_changes");

    @Override
    public String questionId() {
        return "Q1156";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        final int[] directAbove = new int[]{0};
        final int[] directEast = new int[]{0};
        final int[] weakEast2 = new int[]{0};
        final BlockPos center = QuestionArena.ORIGIN.above();
        final BlockPos above = center.above();
        final BlockPos east = center.east();
        final BlockPos east2 = east.east();

        Block neighborBlock = getOrRegisterNeighborBlock(OBSERVER_BLOCK_ID, directAbove, directEast, above, east);
        Block weakBlock = getOrRegisterWeakBlock(WEAK_BLOCK_ID, weakEast2, east2);

        BlockState prevCenter = level.getBlockState(center);
        BlockState prevAbove = level.getBlockState(above);
        BlockState prevEast = level.getBlockState(east);
        BlockState prevEast2 = level.getBlockState(east2);

        try {
            level.setBlock(center, Blocks.CHEST.defaultBlockState(), 2);
            level.setBlock(above, neighborBlock.defaultBlockState(), 2);
            level.setBlock(east, neighborBlock.defaultBlockState(), 2);
            level.setBlock(east2, weakBlock.defaultBlockState(), 2);

            // Reset counters just before calling updateNeighbourForOutputSignal.
            directAbove[0] = 0;
            directEast[0] = 0;
            weakEast2[0] = 0;
            level.updateNeighbourForOutputSignal(center, Blocks.CHEST);

            JsonObject out = new JsonObject();
            out.addProperty("directAboveCount", directAbove[0]);
            out.addProperty("directEastCount", directEast[0]);
            out.addProperty("weakEast2Count", weakEast2[0]);
            ctx.recordReturn("Level.updateNeighbourForOutputSignal", out);

            // Also test with a non-redstone-conductor block at east (glass) and a comparator at west.
            level.setBlock(east, Blocks.GLASS.defaultBlockState(), 2);
            weakEast2[0] = 0;
            level.updateNeighbourForOutputSignal(center, Blocks.CHEST);
            JsonObject glassOut = new JsonObject();
            glassOut.addProperty("case", "glass_between");
            glassOut.addProperty("weakEast2Count", weakEast2[0]);
            ctx.recordReturn("Level.updateNeighbourForOutputSignal", glassOut);
        } finally {
            level.setBlock(east2, prevEast2, 2);
            level.setBlock(east, prevEast, 2);
            level.setBlock(above, prevAbove, 2);
            level.setBlock(center, prevCenter, 2);
        }
    }

    @SuppressWarnings("unchecked")
    private static Block getOrRegisterNeighborBlock(
            ResourceLocation id, int[] directAbove, int[] directEast, BlockPos above, BlockPos east) {
        Block existing = ForgeRegistries.BLOCKS.getValue(id);
        if (ForgeRegistries.BLOCKS.containsKey(id) && existing != null) {
            return existing;
        }
        ForgeRegistry<Block> blockReg = (ForgeRegistry<Block>) ForgeRegistries.BLOCKS;
        MappedRegistry<?> builtinBlocks = (MappedRegistry<?>) (Object) BuiltInRegistries.BLOCK;
        builtinBlocks.unfreeze();
        blockReg.unfreeze();
        try {
            Block block = new Block(BlockBehaviour.Properties.copy(Blocks.STONE)) {
                @Override
                public void onNeighborChange(BlockState state, LevelReader lvl, BlockPos pos, BlockPos neighbor) {
                    if (pos.equals(above)) {
                        directAbove[0]++;
                    } else if (pos.equals(east)) {
                        directEast[0]++;
                    }
                }
            };
            blockReg.register(id, block);
            return block;
        } finally {
            blockReg.freeze();
            builtinBlocks.freeze();
        }
    }

    @SuppressWarnings("unchecked")
    private static Block getOrRegisterWeakBlock(ResourceLocation id, int[] weakEast2, BlockPos east2) {
        Block existing = ForgeRegistries.BLOCKS.getValue(id);
        if (ForgeRegistries.BLOCKS.containsKey(id) && existing != null) {
            return existing;
        }
        ForgeRegistry<Block> blockReg = (ForgeRegistry<Block>) ForgeRegistries.BLOCKS;
        MappedRegistry<?> builtinBlocks = (MappedRegistry<?>) (Object) BuiltInRegistries.BLOCK;
        builtinBlocks.unfreeze();
        blockReg.unfreeze();
        try {
            Block block = new Block(BlockBehaviour.Properties.copy(Blocks.STONE)) {
                @Override
                public boolean getWeakChanges(BlockState state, LevelReader lvl, BlockPos pos) {
                    return true;
                }

                @Override
                public void neighborChanged(BlockState state, Level lvl, BlockPos pos, Block fromBlock, BlockPos fromPos, boolean moving) {
                    if (pos.equals(east2)) {
                        weakEast2[0]++;
                    }
                }
            };
            blockReg.register(id, block);
            return block;
        } finally {
            blockReg.freeze();
            builtinBlocks.freeze();
        }
    }
}
