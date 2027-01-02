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
import net.minecraft.world.level.block.SugarCaneBlock;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.minecraftforge.common.IPlantable;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

/**
 * Q1279: {@code net/minecraft/world/level/block/SugarCaneBlock#m_7898_} (canSurvive).
 *
 * <p>Covers both Forge edits in {@code patches/net/minecraft/world/level/block/SugarCaneBlock.java.patch}:
 * <ul>
 *   <li>#3.1: {@code soil.canSustainPlant(level, pos.below(), Direction.UP, this)}</li>
 *   <li>#4.1: {@code state.canBeHydrated(level, pos, fluidstate, adjacentPos)} replacing water tag check</li>
 * </ul>
 */
public final class Q1279Scenario implements QuestionScenario {
    private static final ResourceLocation SUSTAIN_SOIL_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1279_sustain_soil");
    private static final ResourceLocation HYDRATE_CANE_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1279_hydrate_cane");
    private static final BlockPos CANE_POS = QuestionArena.ORIGIN;
    private static final BlockPos SOIL_POS = QuestionArena.ORIGIN.below();
    private static final BlockPos ADJACENT_POS = QuestionArena.ORIGIN.below().east();

    @Override
    public String questionId() {
        return "Q1279";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Block sustainSoil = getOrRegisterSustainSoil();
        SugarCaneBlock hydrateCane = getOrRegisterHydrateCane();
        clearArea(level);
        try {
            // Case 1 (#3.1): custom soil sustains sugar cane without adjacent water -> Forge true, vanilla false.
            runCase(ctx, level, "custom_soil_dry", Blocks.SUGAR_CANE, sustainSoil, Blocks.STONE);

            // Case 2 (#4.1): custom cane hydrated by lava on sand (sand.canSustainPlant is false) -> Forge true, vanilla false.
            runCase(ctx, level, "custom_cane_sand_lava", hydrateCane, Blocks.SAND, Blocks.LAVA);

            // Case 3: custom cane on sand without lava -> false.
            runCase(ctx, level, "custom_cane_sand_dry", hydrateCane, Blocks.SAND, Blocks.STONE);

            // Case 4: vanilla cane on sand with water -> true.
            runCase(ctx, level, "vanilla_sand_water", Blocks.SUGAR_CANE, Blocks.SAND, Blocks.WATER);

            // Case 5: vanilla cane on sand with frosted ice -> true.
            runCase(ctx, level, "vanilla_sand_frosted_ice", Blocks.SUGAR_CANE, Blocks.SAND, Blocks.FROSTED_ICE);

            // Case 6: vanilla cane on sand dry -> false.
            runCase(ctx, level, "vanilla_sand_dry", Blocks.SUGAR_CANE, Blocks.SAND, Blocks.STONE);

            // Case 7: vanilla cane on sugar cane -> true.
            runCase(ctx, level, "vanilla_on_cane", Blocks.SUGAR_CANE, Blocks.SUGAR_CANE, Blocks.STONE);

            // Case 8: vanilla cane on stone -> false.
            runCase(ctx, level, "vanilla_on_stone", Blocks.SUGAR_CANE, Blocks.STONE, Blocks.STONE);
        } finally {
            clearArea(level);
        }
    }

    private static void runCase(ScenarioContext ctx, ServerLevel level, String caseName,
                                Block cane, Block soil, Block adjacent) {
        clearArea(level);
        level.setBlock(SOIL_POS, soil.defaultBlockState(), 3);
        level.setBlock(ADJACENT_POS, adjacent.defaultBlockState(), 3);
        boolean canSurvive = cane.defaultBlockState().canSurvive(level, CANE_POS);

        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("canSurvive", canSurvive);
        ctx.recordReturn("SugarCaneBlock.canSurvive", out);
    }

    private static void clearArea(ServerLevel level) {
        level.setBlock(CANE_POS, Blocks.AIR.defaultBlockState(), 3);
        level.setBlock(SOIL_POS, Blocks.STONE.defaultBlockState(), 3);
        level.setBlock(ADJACENT_POS, Blocks.STONE.defaultBlockState(), 3);
    }

    @SuppressWarnings("unchecked")
    private static Block getOrRegisterSustainSoil() {
        Block existing = ForgeRegistries.BLOCKS.getValue(SUSTAIN_SOIL_ID);
        if (ForgeRegistries.BLOCKS.containsKey(SUSTAIN_SOIL_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Block> blockReg = (ForgeRegistry<Block>) ForgeRegistries.BLOCKS;
        MappedRegistry<?> builtinBlocks = (MappedRegistry<?>) (Object) BuiltInRegistries.BLOCK;
        builtinBlocks.unfreeze();
        blockReg.unfreeze();
        try {
            Block soil = new Block(BlockBehaviour.Properties.copy(Blocks.STONE)) {
                @Override
                public boolean canSustainPlant(BlockState state, BlockGetter getter, BlockPos pos,
                                               Direction facing, IPlantable plantable) {
                    return true;
                }
            };
            blockReg.register(SUSTAIN_SOIL_ID, soil);
            return soil;
        } finally {
            blockReg.freeze();
            builtinBlocks.freeze();
        }
    }

    @SuppressWarnings("unchecked")
    private static SugarCaneBlock getOrRegisterHydrateCane() {
        Block existing = ForgeRegistries.BLOCKS.getValue(HYDRATE_CANE_ID);
        if (ForgeRegistries.BLOCKS.containsKey(HYDRATE_CANE_ID) && existing instanceof SugarCaneBlock cane) {
            return cane;
        }
        ForgeRegistry<Block> blockReg = (ForgeRegistry<Block>) ForgeRegistries.BLOCKS;
        MappedRegistry<?> builtinBlocks = (MappedRegistry<?>) (Object) BuiltInRegistries.BLOCK;
        builtinBlocks.unfreeze();
        blockReg.unfreeze();
        try {
            SugarCaneBlock cane = new SugarCaneBlock(BlockBehaviour.Properties.copy(Blocks.SUGAR_CANE)) {
                @Override
                public boolean canBeHydrated(BlockState state, BlockGetter getter, BlockPos pos,
                                             FluidState fluid, BlockPos fluidPos) {
                    return fluid.getType() == Fluids.LAVA || fluid.getType() == Fluids.FLOWING_LAVA;
                }
            };
            blockReg.register(HYDRATE_CANE_ID, cane);
            return cane;
        } finally {
            blockReg.freeze();
            builtinBlocks.freeze();
        }
    }
}
