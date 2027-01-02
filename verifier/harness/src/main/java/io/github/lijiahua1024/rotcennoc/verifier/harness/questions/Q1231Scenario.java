package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FarmBlock;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.common.IPlantable;
import net.minecraftforge.common.PlantType;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

/**
 * Q1231: {@code net/minecraft/world/level/block/FarmBlock#m_53250_} (shouldMaintainFarmland).
 *
 * <p>Covers {@code patches/net/minecraft/world/level/block/FarmBlock.java.patch#2.1}:
 * checks {@code plant instanceof IPlantable && state.canSustainPlant(...)} instead of
 * {@code BlockTags.MAINTAINS_FARMLAND}.
 */
public final class Q1231Scenario implements QuestionScenario {
    private static final ResourceLocation PLANT_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1231_plantable_block");
    private static final ResourceLocation NO_SUSTAIN_FARM_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1231_no_sustain_farm");
    private static final BlockPos FARM_POS = QuestionArena.ORIGIN.above(2);
    private static final BlockPos PLANT_POS = FARM_POS.above();

    @Override
    public String questionId() {
        return "Q1231";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Block customPlant = getOrRegisterCustomPlant();
        Block noSustainFarm = getOrRegisterNoSustainFarm();
        try {
            // Case 1: dry vanilla farmland under custom IPlantable (not in MAINTAINS_FARMLAND).
            // Forge maintains farmland; reverted vanilla turns it into dirt.
            runCase(ctx, level, "custom_plantable_on_farmland",
                    Blocks.FARMLAND.defaultBlockState().setValue(FarmBlock.MOISTURE, 0),
                    customPlant.defaultBlockState());

            // Case 2: dry custom FarmBlock returning canSustainPlant=false under WHEAT (in MAINTAINS_FARMLAND).
            // Forge turns it into dirt; reverted vanilla keeps farmland.
            runCase(ctx, level, "wheat_on_no_sustain_farm",
                    noSustainFarm.defaultBlockState().setValue(FarmBlock.MOISTURE, 0),
                    Blocks.WHEAT.defaultBlockState());

            // Case 3: dry vanilla farmland under STONE (not IPlantable) -> false branch.
            runCase(ctx, level, "stone_on_farmland",
                    Blocks.FARMLAND.defaultBlockState().setValue(FarmBlock.MOISTURE, 0),
                    Blocks.STONE.defaultBlockState());
        } finally {
            level.setBlock(PLANT_POS, Blocks.AIR.defaultBlockState(), 3);
            level.setBlock(FARM_POS, Blocks.AIR.defaultBlockState(), 3);
        }
    }

    private static void runCase(ScenarioContext ctx, ServerLevel level, String caseName,
                                BlockState farmState, BlockState plantState) {
        level.setBlock(FARM_POS, farmState, 3);
        level.setBlock(PLANT_POS, plantState, 3);
        level.getBlockState(FARM_POS).randomTick(level, FARM_POS, RandomSource.create(1234L));
        BlockState after = level.getBlockState(FARM_POS);
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("stayedDirt", after.is(Blocks.DIRT));
        out.addProperty("after", after.getBlock().builtInRegistryHolder().key().location().toString());
        ctx.recordReturn("FarmBlock.shouldMaintainFarmland", out);
    }

    @SuppressWarnings("unchecked")
    private static Block getOrRegisterCustomPlant() {
        Block existing = ForgeRegistries.BLOCKS.getValue(PLANT_ID);
        if (ForgeRegistries.BLOCKS.containsKey(PLANT_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Block> blockReg = (ForgeRegistry<Block>) ForgeRegistries.BLOCKS;
        MappedRegistry<?> builtinBlocks = (MappedRegistry<?>) (Object) BuiltInRegistries.BLOCK;
        builtinBlocks.unfreeze();
        blockReg.unfreeze();
        try {
            Block block = new CustomPlantBlock();
            blockReg.register(PLANT_ID, block);
            return block;
        } finally {
            blockReg.freeze();
            builtinBlocks.freeze();
        }
    }

    @SuppressWarnings("unchecked")
    private static Block getOrRegisterNoSustainFarm() {
        Block existing = ForgeRegistries.BLOCKS.getValue(NO_SUSTAIN_FARM_ID);
        if (ForgeRegistries.BLOCKS.containsKey(NO_SUSTAIN_FARM_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Block> blockReg = (ForgeRegistry<Block>) ForgeRegistries.BLOCKS;
        MappedRegistry<?> builtinBlocks = (MappedRegistry<?>) (Object) BuiltInRegistries.BLOCK;
        builtinBlocks.unfreeze();
        blockReg.unfreeze();
        try {
            Block block = new FarmBlock(BlockBehaviour.Properties.copy(Blocks.FARMLAND)) {
                @Override
                public boolean canSustainPlant(BlockState state, BlockGetter getter, BlockPos pos,
                                               Direction facing, IPlantable plantable) {
                    return false;
                }
            };
            blockReg.register(NO_SUSTAIN_FARM_ID, block);
            return block;
        } finally {
            blockReg.freeze();
            builtinBlocks.freeze();
        }
    }

    private static final class CustomPlantBlock extends Block implements IPlantable {
        CustomPlantBlock() {
            super(BlockBehaviour.Properties.copy(Blocks.WHEAT));
        }

        @Override
        public PlantType getPlantType(BlockGetter level, BlockPos pos) {
            return PlantType.CROP;
        }

        @Override
        public BlockState getPlant(BlockGetter level, BlockPos pos) {
            return this.defaultBlockState();
        }
    }
}
