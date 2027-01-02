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
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ConcretePowderBlock;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

/**
 * Q1215: {@code net/minecraft/world/level/block/ConcretePowderBlock#m_48792_} (onLand).
 *
 * <p>Covers {@code ConcretePowderBlock.java.patch#1.1}: calling
 * {@code shouldSolidify(level, pos, fallingState, replacedState.getFluidState())} instead of
 * {@code shouldSolidify(level, pos, replacedState)}.
 */
public final class Q1215Scenario implements QuestionScenario {
    private static final ResourceLocation CUSTOM_POWDER_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1215_lava_powder");
    private static final ResourceLocation STURDY_LAVA_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1215_sturdy_lava");
    private static final BlockPos POS = QuestionArena.ORIGIN;

    @Override
    public String questionId() {
        return "Q1215";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Block customPowder = getOrRegisterCustomPowder();
        Block sturdyLava = getOrRegisterSturdyLava();
        BlockState powderState = customPowder.defaultBlockState();

        BlockState origBelow = level.getBlockState(POS.below());
        BlockState origEast = level.getBlockState(POS.east());
        try {
            level.setBlock(POS.below(), Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            level.setBlock(POS.east(), Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            // Discriminator: replacedState is LAVA (vanilla canBeHydrated is false); fallingState hydrates in LAVA.
            runCase(ctx, level, customPowder, powderState, Blocks.LAVA.defaultBlockState(), "land_in_lava");
            // Non-hydrating air case (covers false branch).
            runCase(ctx, level, customPowder, powderState, Blocks.AIR.defaultBlockState(), "land_in_air");
            // Adjacent lava below only (covers Direction.DOWN skip inside touchesLiquid).
            level.setBlock(POS.below(), Blocks.LAVA.defaultBlockState(), Block.UPDATE_CLIENTS);
            runCase(ctx, level, customPowder, powderState, Blocks.AIR.defaultBlockState(), "land_above_lava_only");
            // Lava at POS with replacedState=AIR enters touchesLiquid and covers branch#2 notTaken on Direction.DOWN.
            level.setBlock(POS.below(), Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            level.setBlock(POS, Blocks.LAVA.defaultBlockState(), Block.UPDATE_CLIENTS);
            runCaseWithoutSet(ctx, level, customPowder, powderState, Blocks.AIR.defaultBlockState(), "world_lava_replaced_air");
            // Adjacent water on east (non-hydrating fluid for custom powder; covers touchesLiquid false edge).
            level.setBlock(POS.east(), Blocks.WATER.defaultBlockState(), Block.UPDATE_CLIENTS);
            runCase(ctx, level, customPowder, powderState, Blocks.AIR.defaultBlockState(), "land_beside_water");
            // Adjacent sturdy lava block on east (hydrating fluid AND sturdy face; covers branch#4 taken).
            level.setBlock(POS.east(), sturdyLava.defaultBlockState(), Block.UPDATE_CLIENTS);
            runCase(ctx, level, customPowder, powderState, Blocks.AIR.defaultBlockState(), "land_beside_sturdy_lava");
            // Adjacent lava on east (hydrating fluid; covers shouldSolidify/touchesLiquid true edges).
            level.setBlock(POS.east(), Blocks.LAVA.defaultBlockState(), Block.UPDATE_CLIENTS);
            runCase(ctx, level, customPowder, powderState, Blocks.AIR.defaultBlockState(), "land_beside_lava");
        } finally {
            level.setBlock(POS, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            level.setBlock(POS.below(), origBelow, Block.UPDATE_CLIENTS);
            level.setBlock(POS.east(), origEast, Block.UPDATE_CLIENTS);
        }
    }

    private static void runCase(ScenarioContext ctx, ServerLevel level, Block powder,
                                BlockState fallingState, BlockState replacedState, String caseName) {
        level.setBlock(POS, replacedState, Block.UPDATE_CLIENTS);
        runCaseWithoutSet(ctx, level, powder, fallingState, replacedState, caseName);
    }

    private static void runCaseWithoutSet(ScenarioContext ctx, ServerLevel level, Block powder,
                                          BlockState fallingState, BlockState replacedState, String caseName) {
        ((ConcretePowderBlock) powder).onLand(level, POS, fallingState, replacedState, null);
        Block resultBlock = level.getBlockState(POS).getBlock();

        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("resultBlock", BuiltInRegistries.BLOCK.getKey(resultBlock).toString());
        ctx.recordReturn("ConcretePowderBlock.onLand", out);
    }

    @SuppressWarnings("unchecked")
    private static Block getOrRegisterCustomPowder() {
        Block existing = ForgeRegistries.BLOCKS.getValue(CUSTOM_POWDER_ID);
        if (ForgeRegistries.BLOCKS.containsKey(CUSTOM_POWDER_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Block> blockReg = (ForgeRegistry<Block>) ForgeRegistries.BLOCKS;
        MappedRegistry<?> builtinBlocks = (MappedRegistry<?>) (Object) BuiltInRegistries.BLOCK;
        builtinBlocks.unfreeze();
        blockReg.unfreeze();
        try {
            Block powder = new ConcretePowderBlock(Blocks.GOLD_BLOCK, BlockBehaviour.Properties.copy(Blocks.SAND)) {
                @Override
                public boolean canBeHydrated(BlockState state, BlockGetter level, BlockPos pos,
                                             FluidState fluid, BlockPos fluidPos) {
                    return fluid.is(FluidTags.LAVA);
                }
            };
            blockReg.register(CUSTOM_POWDER_ID, powder);
            return powder;
        } finally {
            blockReg.freeze();
            builtinBlocks.freeze();
        }
    }

    @SuppressWarnings("unchecked")
    private static Block getOrRegisterSturdyLava() {
        Block existing = ForgeRegistries.BLOCKS.getValue(STURDY_LAVA_ID);
        if (ForgeRegistries.BLOCKS.containsKey(STURDY_LAVA_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Block> blockReg = (ForgeRegistry<Block>) ForgeRegistries.BLOCKS;
        MappedRegistry<?> builtinBlocks = (MappedRegistry<?>) (Object) BuiltInRegistries.BLOCK;
        builtinBlocks.unfreeze();
        blockReg.unfreeze();
        try {
            Block b = new Block(BlockBehaviour.Properties.copy(Blocks.STONE)) {
                @Override
                public FluidState getFluidState(BlockState state) {
                    return Fluids.LAVA.defaultFluidState();
                }
            };
            blockReg.register(STURDY_LAVA_ID, b);
            for (BlockState s : b.getStateDefinition().getPossibleStates()) {
                s.initCache();
            }
            return b;
        } finally {
            blockReg.freeze();
            builtinBlocks.freeze();
        }
    }
}
