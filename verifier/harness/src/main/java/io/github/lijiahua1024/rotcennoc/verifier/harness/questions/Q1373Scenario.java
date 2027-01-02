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
import net.minecraft.world.level.material.FlowingFluid;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.pathfinder.BlockPathTypes;
import net.minecraft.world.level.pathfinder.PathComputationType;
import net.minecraft.world.level.pathfinder.WalkNodeEvaluator;
import net.minecraftforge.fluids.FluidType;
import net.minecraftforge.fluids.ForgeFlowingFluid;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

/**
 * Q1373: {@code net/minecraft/world/level/pathfinder/WalkNodeEvaluator#m_77643_}
 * (getBlockPathTypeRaw).
 *
 * <p>Covers all 3 Forge changes:
 * <ul>
 *   <li>#4.1: {@code blockstate.getBlockPathType(level, pos, null)}</li>
 *   <li>#5.1: {@code fluidstate.getBlockPathType(level, pos, null, false)}</li>
 *   <li>#6.1: {@code fluidstate.getBlockPathType(level, pos, null, true)}</li>
 * </ul>
 */
public final class Q1373Scenario implements QuestionScenario {
    private static final ResourceLocation BLOCK_OVERRIDE_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1373_block_path_override");
    private static final ResourceLocation LOGGABLE_FLUID_BLOCK_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1373_loggable_fluid_block");
    private static final ResourceLocation FLUID_TYPE_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1373_path_fluid_type");
    private static final ResourceLocation FLUID_SRC_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1373_path_fluid");
    private static final ResourceLocation FLUID_FLOW_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1373_path_fluid_flowing");
    private static final BlockPos POS = QuestionArena.ORIGIN;

    @Override
    public String questionId() {
        return "Q1373";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ensureRegistered();
        Block overrideBlock = ForgeRegistries.BLOCKS.getValue(BLOCK_OVERRIDE_ID);
        Block fluidBlock = ForgeRegistries.BLOCKS.getValue(LOGGABLE_FLUID_BLOCK_ID);

        try {
            // #4.1 taken: block overrides getBlockPathType to TRAPDOOR.
            runCase(ctx, level, Blocks.STONE, overrideBlock.defaultBlockState(), "block_override", false);
            // #5.1 taken: fluid below marker GOLD_BLOCK returns BREACH when canFluidLog=false.
            runCase(ctx, level, Blocks.GOLD_BLOCK, fluidBlock.defaultBlockState(), "fluid_non_loggable_override", true);
            // #6.1 taken: fluid below marker IRON_BLOCK returns null for non-loggable, WALKABLE_DOOR for loggable.
            runCase(ctx, level, Blocks.IRON_BLOCK, fluidBlock.defaultBlockState(), "fluid_loggable_override", true);
            // Fallthrough (all hooks return null) -> OPEN.
            runCase(ctx, level, Blocks.DIAMOND_BLOCK, fluidBlock.defaultBlockState(), "fluid_no_override", true);
            // Solid block baseline -> BLOCKED.
            runCase(ctx, level, Blocks.STONE, Blocks.STONE.defaultBlockState(), "plain_stone", false);
        } finally {
            level.setBlock(POS, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            level.setBlock(POS.below(), Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS);
        }
    }

    private static void runCase(ScenarioContext ctx, ServerLevel level, Block below,
                                BlockState target, String caseName, boolean expectCustomFluid) {
        level.setBlock(POS.below(), below.defaultBlockState(), Block.UPDATE_CLIENTS);
        level.setBlock(POS, target, Block.UPDATE_CLIENTS);
        FluidState fs = level.getFluidState(POS);
        if (expectCustomFluid && fs.isEmpty()) {
            throw new IllegalStateException("Expected custom fluid at " + POS + " for " + caseName + ", got EMPTY (block=" + BuiltInRegistries.BLOCK.getKey(level.getBlockState(POS).getBlock()) + ")");
        }
        BlockPathTypes type = ExposedEvaluator.raw(level, POS);
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("fluidId", BuiltInRegistries.FLUID.getKey(fs.getType()).toString());
        out.addProperty("pathType", type.name());
        ctx.recordReturn("WalkNodeEvaluator.getBlockPathTypeRaw", out);
    }

    @SuppressWarnings("unchecked")
    private static void ensureRegistered() {
        ForgeRegistry<FluidType> ftReg = (ForgeRegistry<FluidType>) ForgeRegistries.FLUID_TYPES.get();
        ForgeRegistry<Fluid> fluidReg = (ForgeRegistry<Fluid>) ForgeRegistries.FLUIDS;
        ForgeRegistry<Block> blockReg = (ForgeRegistry<Block>) ForgeRegistries.BLOCKS;
        MappedRegistry<?> builtinFluids = (MappedRegistry<?>) (Object) BuiltInRegistries.FLUID;
        MappedRegistry<?> builtinBlocks = (MappedRegistry<?>) (Object) BuiltInRegistries.BLOCK;

        if (!ftReg.containsKey(FLUID_TYPE_ID)) {
            ftReg.unfreeze();
            try {
                FluidType ft = new FluidType(FluidType.Properties.create()) {
                    @Override
                    public BlockPathTypes getBlockPathType(FluidState state, BlockGetter level, BlockPos pos,
                                                           Mob mob, boolean canFluidLog) {
                        BlockState below = level.getBlockState(pos.below());
                        if (!canFluidLog && below.is(Blocks.GOLD_BLOCK)) {
                            return BlockPathTypes.BREACH;
                        }
                        if (canFluidLog && below.is(Blocks.IRON_BLOCK)) {
                            return BlockPathTypes.WALKABLE_DOOR;
                        }
                        return null;
                    }
                };
                ftReg.register(FLUID_TYPE_ID, ft);
            } finally {
                ftReg.freeze();
            }
        }

        if (!fluidReg.containsKey(FLUID_SRC_ID)) {
            builtinFluids.unfreeze();
            fluidReg.unfreeze();
            try {
                ForgeFlowingFluid.Properties props = new ForgeFlowingFluid.Properties(
                        () -> {
                            FluidType resolved = ForgeRegistries.FLUID_TYPES.get().getValue(FLUID_TYPE_ID);
                            if (resolved == null) {
                                throw new IllegalStateException("Missing fluid type: " + FLUID_TYPE_ID);
                            }
                            return resolved;
                        },
                        () -> (FlowingFluid) ForgeRegistries.FLUIDS.getValue(FLUID_SRC_ID),
                        () -> (FlowingFluid) ForgeRegistries.FLUIDS.getValue(FLUID_FLOW_ID)
                );
                fluidReg.register(FLUID_SRC_ID, new ForgeFlowingFluid.Source(props) {
                    @Override
                    public BlockPathTypes getBlockPathType(FluidState state, BlockGetter level, BlockPos pos,
                                                           Mob mob, boolean canFluidLog) {
                        BlockState below = level.getBlockState(pos.below());
                        if (!canFluidLog && below.is(Blocks.GOLD_BLOCK)) {
                            return BlockPathTypes.BREACH;
                        }
                        if (canFluidLog && below.is(Blocks.IRON_BLOCK)) {
                            return BlockPathTypes.WALKABLE_DOOR;
                        }
                        return null;
                    }
                });
                fluidReg.register(FLUID_FLOW_ID, new ForgeFlowingFluid.Flowing(props));
            } finally {
                fluidReg.freeze();
                builtinFluids.freeze();
            }
        }

        if (!blockReg.containsKey(BLOCK_OVERRIDE_ID) || !blockReg.containsKey(LOGGABLE_FLUID_BLOCK_ID)) {
            builtinBlocks.unfreeze();
            blockReg.unfreeze();
            try {
                if (!blockReg.containsKey(BLOCK_OVERRIDE_ID)) {
                    Block b = new Block(BlockBehaviour.Properties.copy(Blocks.STONE)) {
                        @Override
                        public BlockPathTypes getBlockPathType(BlockState state, BlockGetter level, BlockPos pos, Mob mob) {
                            return BlockPathTypes.TRAPDOOR;
                        }
                    };
                    blockReg.register(BLOCK_OVERRIDE_ID, b);
                }
                if (!blockReg.containsKey(LOGGABLE_FLUID_BLOCK_ID)) {
                    Block fb = new Block(BlockBehaviour.Properties.of().noCollission()) {
                        @Override
                        public FluidState getFluidState(BlockState state) {
                            Fluid src = ForgeRegistries.FLUIDS.getValue(FLUID_SRC_ID);
                            if (src == null) {
                                throw new IllegalStateException("Missing fluid: " + FLUID_SRC_ID);
                            }
                            return src.defaultFluidState();
                        }

                        @Override
                        public boolean isPathfindable(BlockState state, BlockGetter level, BlockPos pos,
                                                      PathComputationType type) {
                            return true;
                        }
                    };
                    blockReg.register(LOGGABLE_FLUID_BLOCK_ID, fb);
                    for (BlockState s : fb.getStateDefinition().getPossibleStates()) {
                        s.initCache();
                    }
                }
            } finally {
                blockReg.freeze();
                builtinBlocks.freeze();
            }
        }
    }

    private static final class ExposedEvaluator extends WalkNodeEvaluator {
        static BlockPathTypes raw(BlockGetter level, BlockPos pos) {
            return WalkNodeEvaluator.getBlockPathTypeRaw(level, pos);
        }
    }
}
