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
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.pathfinder.BlockPathTypes;
import net.minecraft.world.level.pathfinder.WalkNodeEvaluator;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

/**
 * Q1372: {@code net/minecraft/world/level/pathfinder/WalkNodeEvaluator#m_77607_} (checkNeighbourBlocks).
 *
 * <p>Covers {@code patches/net/minecraft/world/level/pathfinder/WalkNodeEvaluator.java.patch#3.1}:
 * querying {@code BlockState#getAdjacentBlockPathType} and {@code FluidState#getAdjacentBlockPathType}.
 */
public final class Q1372Scenario implements QuestionScenario {
    private static final ResourceLocation CUSTOM_BLOCK_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1372_custom_path_block");
    private static final BlockPos CENTER_POS = QuestionArena.ORIGIN;
    private static final BlockPos NEIGHBOUR_POS = CENTER_POS.east();

    @Override
    public String questionId() {
        return "Q1372";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Block custom = getOrRegisterCustomPathBlock();
        try {
            level.setBlock(NEIGHBOUR_POS, custom.defaultBlockState(), Block.UPDATE_CLIENTS);
            BlockPathTypes customRes = WalkNodeEvaluator.checkNeighbourBlocks(
                    level, CENTER_POS.mutable(), BlockPathTypes.WALKABLE);

            level.setBlock(NEIGHBOUR_POS, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            BlockPathTypes airRes = WalkNodeEvaluator.checkNeighbourBlocks(
                    level, CENTER_POS.mutable(), BlockPathTypes.WALKABLE);

            JsonObject out = new JsonObject();
            out.addProperty("customResult", customRes.name());
            out.addProperty("airResult", airRes.name());
            ctx.recordReturn("WalkNodeEvaluator.checkNeighbourBlocks", out);
        } finally {
            level.setBlock(NEIGHBOUR_POS, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
        }
    }

    @SuppressWarnings("unchecked")
    private static Block getOrRegisterCustomPathBlock() {
        Block existing = ForgeRegistries.BLOCKS.getValue(CUSTOM_BLOCK_ID);
        if (ForgeRegistries.BLOCKS.containsKey(CUSTOM_BLOCK_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Block> blockReg = (ForgeRegistry<Block>) ForgeRegistries.BLOCKS;
        MappedRegistry<?> builtinBlocks = (MappedRegistry<?>) (Object) BuiltInRegistries.BLOCK;
        builtinBlocks.unfreeze();
        blockReg.unfreeze();
        try {
            Block custom = new Block(BlockBehaviour.Properties.copy(Blocks.STONE)) {
                @Override
                public BlockPathTypes getAdjacentBlockPathType(BlockState state, BlockGetter level,
                                                               BlockPos pos, Mob mob, BlockPathTypes originalType) {
                    return BlockPathTypes.DANGER_FIRE;
                }
            };
            blockReg.register(CUSTOM_BLOCK_ID, custom);
            return custom;
        } finally {
            blockReg.freeze();
            builtinBlocks.freeze();
        }
    }
}
