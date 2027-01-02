package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestHooks;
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
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.FlowingFluid;
import net.minecraft.world.level.material.Fluid;
import net.minecraftforge.fluids.FluidInteractionRegistry;
import net.minecraftforge.fluids.FluidType;
import net.minecraftforge.fluids.ForgeFlowingFluid;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

/**
 * Q1250: {@code net/minecraft/world/level/block/LiquidBlock#m_6861_} (neighborChanged).
 *
 * <p>Covers {@code patches/net/minecraft/world/level/block/LiquidBlock.java.patch#5.1}:
 * {@code if (!FluidInteractionRegistry.canInteract(level, pos))}.
 */
public final class Q1250Scenario implements QuestionScenario {
    private static final ResourceLocation FLUID_TYPE_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1250_custom_fluid_type");
    private static final ResourceLocation FLUID_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1250_custom_fluid");
    private static final ResourceLocation FLUID_FLOWING_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1250_custom_fluid_flowing");
    private static final ResourceLocation FLUID_BLOCK_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1250_custom_fluid_block");
    private static final BlockPos TARGET = QuestionArena.ORIGIN;

    @Override
    public String questionId() {
        return "Q1250";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        QuestionArena.clearArena(level);
        ensureCustomFluidRegistered();
        Block customLiquid = ForgeRegistries.BLOCKS.getValue(FLUID_BLOCK_ID);
        Fluid customSource = ForgeRegistries.FLUIDS.getValue(FLUID_ID);

        final String[] currentCase = new String[]{""};
        try (QuestionArena.TestHookScope hooks = QuestionArena.testHooks(ctx, () -> currentCase[0])) {
            // Case 1: custom FluidInteractionRegistry rule turns custom fluid next to GOLD_BLOCK into DIAMOND_BLOCK.
            currentCase[0] = "custom_interaction_hits_gold";
            level.setBlock(TARGET, customLiquid.defaultBlockState(), 2);
            level.setBlock(TARGET.east(), Blocks.GOLD_BLOCK.defaultBlockState(), 2);
            boolean ftMatches = level.getFluidState(TARGET).getFluidType()
                    == ForgeRegistries.FLUID_TYPES.get().getValue(FLUID_TYPE_ID);
            boolean goldEast = level.getBlockState(TARGET.east()).is(Blocks.GOLD_BLOCK);
            level.getBlockState(TARGET).neighborChanged(level, TARGET, Blocks.GOLD_BLOCK, TARGET.east(), false);
            JsonObject out1 = new JsonObject();
            out1.addProperty("case", "custom_interaction_hits_gold");
            out1.addProperty("fluidTypeMatches", ftMatches);
            out1.addProperty("goldEast", goldEast);
            out1.addProperty("blockAfter", BuiltInRegistries.BLOCK.getKey(level.getBlockState(TARGET).getBlock()).toString());
            out1.addProperty("tickScheduled", level.getFluidTicks().hasScheduledTick(TARGET, customSource));
            ctx.recordReturn("LiquidBlock.neighborChanged", out1);

            // Case 2: no interaction -> remains fluid and schedules tick.
            currentCase[0] = "custom_no_interaction";
            level.setBlock(TARGET.east(), Blocks.STONE.defaultBlockState(), 2);
            level.setBlock(TARGET, customLiquid.defaultBlockState(), 2);
            level.getBlockState(TARGET).neighborChanged(level, TARGET, Blocks.STONE, TARGET.east(), false);
            JsonObject out2 = new JsonObject();
            out2.addProperty("case", "custom_no_interaction");
            out2.addProperty("blockAfter", BuiltInRegistries.BLOCK.getKey(level.getBlockState(TARGET).getBlock()).toString());
            out2.addProperty("tickScheduled", level.getFluidTicks().hasScheduledTick(TARGET, customSource));
            ctx.recordReturn("LiquidBlock.neighborChanged", out2);

            // Case 3: vanilla lava + water interaction also hits canInteract == true branch.
            currentCase[0] = "lava_water_interaction";
            level.setBlock(TARGET, Blocks.LAVA.defaultBlockState(), 2);
            level.setBlock(TARGET.east(), Blocks.WATER.defaultBlockState(), 2);
            level.getBlockState(TARGET).neighborChanged(level, TARGET, Blocks.WATER, TARGET.east(), false);
            JsonObject out3 = new JsonObject();
            out3.addProperty("case", "lava_water_interaction");
            out3.addProperty("blockAfter", BuiltInRegistries.BLOCK.getKey(level.getBlockState(TARGET).getBlock()).toString());
            ctx.recordReturn("LiquidBlock.neighborChanged", out3);
        } finally {
            level.setBlock(TARGET, Blocks.AIR.defaultBlockState(), 3);
            level.setBlock(TARGET.east(), Blocks.AIR.defaultBlockState(), 3);
            QuestionArena.clearArena(level);
        }
    }

    @SuppressWarnings("unchecked")
    private static void ensureCustomFluidRegistered() {
        ForgeRegistry<FluidType> typeReg = (ForgeRegistry<FluidType>) ForgeRegistries.FLUID_TYPES.get();
        if (!typeReg.containsKey(FLUID_TYPE_ID)) {
            typeReg.unfreeze();
            try {
                FluidType ft = new FluidType(FluidType.Properties.create());
                typeReg.register(FLUID_TYPE_ID, ft);
                FluidInteractionRegistry.addInteraction(ft, new FluidInteractionRegistry.InteractionInformation(
                        (lvl, cur, rel, st) -> {
                            boolean hit = lvl.getBlockState(rel).is(Blocks.GOLD_BLOCK);
                            if (hit) {
                                TestHooks.emit("Q1250.goldInteract", "matched", true);
                            }
                            return hit;
                        },
                        Blocks.DIAMOND_BLOCK.defaultBlockState()
                ));
            } finally {
                typeReg.freeze();
            }
        }

        ForgeRegistry<Fluid> fluidReg = (ForgeRegistry<Fluid>) ForgeRegistries.FLUIDS;
        MappedRegistry<?> builtinFluids = (MappedRegistry<?>) (Object) BuiltInRegistries.FLUID;
        if (!fluidReg.containsKey(FLUID_ID)) {
            builtinFluids.unfreeze();
            fluidReg.unfreeze();
            try {
                ForgeFlowingFluid.Properties props = new ForgeFlowingFluid.Properties(
                        () -> ForgeRegistries.FLUID_TYPES.get().getValue(FLUID_TYPE_ID),
                        () -> ForgeRegistries.FLUIDS.getValue(FLUID_ID),
                        () -> ForgeRegistries.FLUIDS.getValue(FLUID_FLOWING_ID))
                        .block(() -> (LiquidBlock) ForgeRegistries.BLOCKS.getValue(FLUID_BLOCK_ID));
                fluidReg.register(FLUID_ID, new ForgeFlowingFluid.Source(props));
                fluidReg.register(FLUID_FLOWING_ID, new ForgeFlowingFluid.Flowing(props));
            } finally {
                fluidReg.freeze();
                builtinFluids.freeze();
            }
        }

        ForgeRegistry<Block> blockReg = (ForgeRegistry<Block>) ForgeRegistries.BLOCKS;
        MappedRegistry<?> builtinBlocks = (MappedRegistry<?>) (Object) BuiltInRegistries.BLOCK;
        if (!blockReg.containsKey(FLUID_BLOCK_ID)) {
            builtinBlocks.unfreeze();
            blockReg.unfreeze();
            try {
                blockReg.register(FLUID_BLOCK_ID, new LiquidBlock(
                        (FlowingFluid) ForgeRegistries.FLUIDS.getValue(FLUID_ID),
                        BlockBehaviour.Properties.copy(Blocks.WATER).noLootTable()));
            } finally {
                blockReg.freeze();
                builtinBlocks.freeze();
            }
        }
    }
}
