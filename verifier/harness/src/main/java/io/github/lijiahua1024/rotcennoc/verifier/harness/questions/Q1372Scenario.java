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
import net.minecraft.world.level.material.EmptyFluid;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.FluidState;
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
    private static final ResourceLocation CUSTOM_FLUID_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1372_custom_path_fluid");
    private static final ResourceLocation CUSTOM_FLUID_BLOCK_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1372_custom_path_fluid_block");
    private static final BlockPos CENTER_POS = QuestionArena.ORIGIN;
    private static final BlockPos NEIGHBOUR_POS = CENTER_POS.east();

    @Override
    public String questionId() {
        return "Q1372";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Block custom = getOrRegisterCustomPathBlock();
        Fluid customFluid = getOrRegisterCustomPathFluid();
        Block customFluidBlock = getOrRegisterCustomFluidBlock(customFluid);
        try {
            level.setBlock(NEIGHBOUR_POS, custom.defaultBlockState(), Block.UPDATE_CLIENTS);
            BlockPathTypes customRes = WalkNodeEvaluator.checkNeighbourBlocks(
                    level, CENTER_POS.mutable(), BlockPathTypes.WALKABLE);

            level.setBlock(NEIGHBOUR_POS, customFluidBlock.defaultBlockState(), Block.UPDATE_CLIENTS);
            BlockPathTypes fluidRes = WalkNodeEvaluator.checkNeighbourBlocks(
                    level, CENTER_POS.mutable(), BlockPathTypes.WALKABLE);

            level.setBlock(NEIGHBOUR_POS, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            BlockPathTypes airRes = WalkNodeEvaluator.checkNeighbourBlocks(
                    level, CENTER_POS.mutable(), BlockPathTypes.WALKABLE);

            JsonObject out = new JsonObject();
            out.addProperty("customResult", customRes.name());
            out.addProperty("fluidResult", fluidRes.name());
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

    @SuppressWarnings("unchecked")
    private static Fluid getOrRegisterCustomPathFluid() {
        Fluid existing = ForgeRegistries.FLUIDS.getValue(CUSTOM_FLUID_ID);
        if (ForgeRegistries.FLUIDS.containsKey(CUSTOM_FLUID_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Fluid> fluidReg = (ForgeRegistry<Fluid>) ForgeRegistries.FLUIDS;
        MappedRegistry<?> builtinFluids = (MappedRegistry<?>) (Object) BuiltInRegistries.FLUID;
        builtinFluids.unfreeze();
        fluidReg.unfreeze();
        try {
            Fluid custom = new EmptyFluid() {
                @Override
                public BlockPathTypes getAdjacentBlockPathType(FluidState state, BlockGetter level,
                                                               BlockPos pos, Mob mob, BlockPathTypes originalType) {
                    return BlockPathTypes.DANGER_OTHER;
                }
            };
            fluidReg.register(CUSTOM_FLUID_ID, custom);
            return custom;
        } finally {
            fluidReg.freeze();
            builtinFluids.freeze();
        }
    }

    @SuppressWarnings("unchecked")
    private static Block getOrRegisterCustomFluidBlock(Fluid fluid) {
        Block existing = ForgeRegistries.BLOCKS.getValue(CUSTOM_FLUID_BLOCK_ID);
        if (ForgeRegistries.BLOCKS.containsKey(CUSTOM_FLUID_BLOCK_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Block> blockReg = (ForgeRegistry<Block>) ForgeRegistries.BLOCKS;
        MappedRegistry<?> builtinBlocks = (MappedRegistry<?>) (Object) BuiltInRegistries.BLOCK;
        builtinBlocks.unfreeze();
        blockReg.unfreeze();
        try {
            Block custom = new Block(BlockBehaviour.Properties.copy(Blocks.STONE)) {
                @Override
                public FluidState getFluidState(BlockState state) {
                    return fluid.defaultFluidState();
                }
            };
            blockReg.register(CUSTOM_FLUID_BLOCK_ID, custom);
            return custom;
        } finally {
            blockReg.freeze();
            builtinBlocks.freeze();
        }
    }
}
