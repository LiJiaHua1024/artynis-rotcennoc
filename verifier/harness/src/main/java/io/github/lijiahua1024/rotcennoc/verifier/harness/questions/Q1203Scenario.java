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
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.common.IPlantable;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

/**
 * Q1203: {@code net/minecraft/world/level/block/BushBlock#m_7898_} (canSurvive).
 *
 * <p>Covers {@code patches/net/minecraft/world/level/block/BushBlock.java.patch#2.1}:
 * checks {@code soil.canSustainPlant} when {@code state.getBlock() == this}.
 */
public final class Q1203Scenario implements QuestionScenario {
    private static final ResourceLocation SUSTAIN_SOIL_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1203_sustain_soil");
    private static final BlockPos BUSH_POS = QuestionArena.ORIGIN;
    private static final BlockPos SOIL_POS = QuestionArena.ORIGIN.below();

    @Override
    public String questionId() {
        return "Q1203";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Block sustainSoil = getOrRegisterSustainSoil();
        try {
            // Case 1: poppy on custom soil -> Forge true via canSustainPlant, reverted vanilla false.
            level.setBlock(SOIL_POS, sustainSoil.defaultBlockState(), 3);
            record(ctx, "poppy_on_custom_soil", Blocks.POPPY.defaultBlockState().canSurvive(level, BUSH_POS));

            // Case 2: state.getBlock() != this -> falls back to mayPlaceOn (false branch).
            record(ctx, "mismatched_state_on_custom_soil",
                    Blocks.POPPY.canSurvive(Blocks.STONE.defaultBlockState(), level, BUSH_POS));

            // Case 3: poppy on grass block -> true.
            level.setBlock(SOIL_POS, Blocks.GRASS_BLOCK.defaultBlockState(), 3);
            record(ctx, "poppy_on_grass", Blocks.POPPY.defaultBlockState().canSurvive(level, BUSH_POS));

            // Case 4: poppy on stone -> false.
            level.setBlock(SOIL_POS, Blocks.STONE.defaultBlockState(), 3);
            record(ctx, "poppy_on_stone", Blocks.POPPY.defaultBlockState().canSurvive(level, BUSH_POS));
        } finally {
            level.setBlock(SOIL_POS, Blocks.STONE.defaultBlockState(), 3);
        }
    }

    private static void record(ScenarioContext ctx, String caseName, boolean canSurvive) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("canSurvive", canSurvive);
        ctx.recordReturn("BushBlock.canSurvive", out);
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
            Block block = new Block(BlockBehaviour.Properties.copy(Blocks.STONE)) {
                @Override
                public boolean canSustainPlant(BlockState state, BlockGetter getter, BlockPos pos,
                                               Direction facing, IPlantable plantable) {
                    return true;
                }
            };
            blockReg.register(SUSTAIN_SOIL_ID, block);
            return block;
        } finally {
            blockReg.freeze();
            builtinBlocks.freeze();
        }
    }
}
