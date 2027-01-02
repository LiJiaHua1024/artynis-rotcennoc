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
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.PitcherCropBlock;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraftforge.common.IPlantable;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

/**
 * Q1256: {@code net/minecraft/world/level/block/PitcherCropBlock#m_7898_} (canSurvive).
 *
 * <p>Covers {@code patches/net/minecraft/world/level/block/PitcherCropBlock.java.patch#1.1}:
 * calling {@code canSustainPlant} on the block below when {@code state.getBlock() == this}.
 */
public final class Q1256Scenario implements QuestionScenario {
    private static final ResourceLocation CUSTOM_SOIL_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1256_pitcher_soil");
    private static final ResourceLocation OTHER_PITCHER_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1256_other_pitcher");
    private static final BlockPos POS = QuestionArena.ORIGIN;

    @Override
    public String questionId() {
        return "Q1256";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        QuestionArena.clearArena(level);
        Block customSoil = getOrRegisterCustomSoil();
        Block otherPitcher = getOrRegisterOtherPitcher();
        BlockState lowerAge0 = Blocks.PITCHER_CROP.defaultBlockState();
        BlockState lowerAge3 = lowerAge0.setValue(PitcherCropBlock.AGE, 3);
        BlockState upper = lowerAge0.setValue(PitcherCropBlock.HALF, DoubleBlockHalf.UPPER);

        try {
            runCase(level, "custom_soil_age0", customSoil.defaultBlockState(), lowerAge0, Blocks.AIR.defaultBlockState(), ctx);
            runCase(level, "farmland_age0", Blocks.FARMLAND.defaultBlockState(), lowerAge0, Blocks.AIR.defaultBlockState(), ctx);
            runCase(level, "stone_age0", Blocks.STONE.defaultBlockState(), lowerAge0, Blocks.AIR.defaultBlockState(), ctx);
            runCase(level, "farmland_age3_air_above", Blocks.FARMLAND.defaultBlockState(), lowerAge3, Blocks.AIR.defaultBlockState(), ctx);
            runCase(level, "farmland_age3_blocked_above", Blocks.FARMLAND.defaultBlockState(), lowerAge3, Blocks.STONE.defaultBlockState(), ctx);
            runCase(level, "upper_half", Blocks.FARMLAND.defaultBlockState(), upper, Blocks.AIR.defaultBlockState(), ctx);

            // Call Blocks.PITCHER_CROP#canSurvive with a different PitcherCropBlock state so state.getBlock() != this.
            BlockState otherState = otherPitcher.defaultBlockState();
            level.setBlock(POS.below(), Blocks.FARMLAND.defaultBlockState(), 2);
            level.setBlock(POS, otherState, 2);
            level.setBlock(POS.above(), Blocks.AIR.defaultBlockState(), 2);
            boolean otherCanSurvive = ((PitcherCropBlock) Blocks.PITCHER_CROP).canSurvive(otherState, level, POS);
            JsonObject out = new JsonObject();
            out.addProperty("case", "other_pitcher_block");
            out.addProperty("canSurvive", otherCanSurvive);
            ctx.recordReturn("PitcherCropBlock.canSurvive", out);
        } finally {
            level.setBlock(POS.below(), Blocks.STONE.defaultBlockState(), 3);
            level.setBlock(POS, Blocks.AIR.defaultBlockState(), 3);
            level.setBlock(POS.above(), Blocks.AIR.defaultBlockState(), 3);
            QuestionArena.clearArena(level);
        }
    }

    private static void runCase(ServerLevel level, String caseName, BlockState below, BlockState crop,
                                BlockState above, ScenarioContext ctx) {
        level.setBlock(POS.below(), below, 2);
        level.setBlock(POS, crop, 2);
        level.setBlock(POS.above(), above, 2);
        boolean canSurvive = crop.canSurvive(level, POS);
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("canSurvive", canSurvive);
        ctx.recordReturn("PitcherCropBlock.canSurvive", out);
    }

    @SuppressWarnings("unchecked")
    private static Block getOrRegisterCustomSoil() {
        Block existing = ForgeRegistries.BLOCKS.getValue(CUSTOM_SOIL_ID);
        if (ForgeRegistries.BLOCKS.containsKey(CUSTOM_SOIL_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Block> blockReg = (ForgeRegistry<Block>) ForgeRegistries.BLOCKS;
        MappedRegistry<?> builtinBlocks = (MappedRegistry<?>) (Object) BuiltInRegistries.BLOCK;
        builtinBlocks.unfreeze();
        blockReg.unfreeze();
        try {
            Block b = new Block(BlockBehaviour.Properties.copy(Blocks.STONE)) {
                @Override
                public boolean canSustainPlant(BlockState state, BlockGetter world, BlockPos pos,
                                               Direction facing, IPlantable plantable) {
                    return plantable instanceof PitcherCropBlock;
                }
            };
            blockReg.register(CUSTOM_SOIL_ID, b);
            return b;
        } finally {
            blockReg.freeze();
            builtinBlocks.freeze();
        }
    }

    @SuppressWarnings("unchecked")
    private static Block getOrRegisterOtherPitcher() {
        Block existing = ForgeRegistries.BLOCKS.getValue(OTHER_PITCHER_ID);
        if (ForgeRegistries.BLOCKS.containsKey(OTHER_PITCHER_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Block> blockReg = (ForgeRegistry<Block>) ForgeRegistries.BLOCKS;
        MappedRegistry<?> builtinBlocks = (MappedRegistry<?>) (Object) BuiltInRegistries.BLOCK;
        builtinBlocks.unfreeze();
        blockReg.unfreeze();
        try {
            Block b = new PitcherCropBlock(BlockBehaviour.Properties.copy(Blocks.PITCHER_CROP));
            blockReg.register(OTHER_PITCHER_ID, b);
            return b;
        } finally {
            blockReg.freeze();
            builtinBlocks.freeze();
        }
    }
}
