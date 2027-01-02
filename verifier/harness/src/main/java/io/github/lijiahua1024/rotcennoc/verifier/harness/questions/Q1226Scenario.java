package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;

/**
 * Q1226: {@code net/minecraft/world/level/block/DoublePlantBlock#m_7898_} (canSurvive).
 *
 * <p>Covers {@code patches/net/minecraft/world/level/block/DoublePlantBlock.java.patch#1.1}:
 * {@code if (state.getBlock() != this) return super.canSurvive(state, level, pos);}.
 */
public final class Q1226Scenario implements QuestionScenario {
    private static final BlockPos PLANT_POS = QuestionArena.ORIGIN;
    private static final BlockPos BELOW_POS = QuestionArena.ORIGIN.below();

    @Override
    public String questionId() {
        return "Q1226";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        BlockState roseLower = Blocks.ROSE_BUSH.defaultBlockState().setValue(DoublePlantBlock.HALF, DoubleBlockHalf.LOWER);
        BlockState roseUpper = Blocks.ROSE_BUSH.defaultBlockState().setValue(DoublePlantBlock.HALF, DoubleBlockHalf.UPPER);
        BlockState peonyUpper = Blocks.PEONY.defaultBlockState().setValue(DoublePlantBlock.HALF, DoubleBlockHalf.UPPER);

        try {
            // Case 1: different block with UPPER half over grass -> Forge delegates to super.canSurvive (true).
            level.setBlock(BELOW_POS, Blocks.GRASS_BLOCK.defaultBlockState(), 3);
            record(ctx, "other_upper_over_grass", Blocks.ROSE_BUSH.canSurvive(peonyUpper, level, PLANT_POS));

            // Case 2: different block with UPPER half over stone -> false.
            level.setBlock(BELOW_POS, Blocks.STONE.defaultBlockState(), 3);
            record(ctx, "other_upper_over_stone", Blocks.ROSE_BUSH.canSurvive(peonyUpper, level, PLANT_POS));

            // Case 3: same block with UPPER half over matching LOWER -> true.
            level.setBlock(BELOW_POS, roseLower, 3);
            record(ctx, "same_upper_over_lower", Blocks.ROSE_BUSH.canSurvive(roseUpper, level, PLANT_POS));

            // Case 4: same block with UPPER half over grass -> false.
            level.setBlock(BELOW_POS, Blocks.GRASS_BLOCK.defaultBlockState(), 3);
            record(ctx, "same_upper_over_grass", Blocks.ROSE_BUSH.canSurvive(roseUpper, level, PLANT_POS));

            // Case 5: LOWER half over grass -> true.
            level.setBlock(BELOW_POS, Blocks.GRASS_BLOCK.defaultBlockState(), 3);
            record(ctx, "lower_over_grass", Blocks.ROSE_BUSH.canSurvive(roseLower, level, PLANT_POS));

            // Case 6: LOWER half over stone -> false.
            level.setBlock(BELOW_POS, Blocks.STONE.defaultBlockState(), 3);
            record(ctx, "lower_over_stone", Blocks.ROSE_BUSH.canSurvive(roseLower, level, PLANT_POS));
        } finally {
            level.setBlock(PLANT_POS, Blocks.AIR.defaultBlockState(), 3);
            level.setBlock(BELOW_POS, Blocks.STONE.defaultBlockState(), 3);
        }
    }

    private static void record(ScenarioContext ctx, String caseName, boolean canSurvive) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("canSurvive", canSurvive);
        ctx.recordReturn("DoublePlantBlock.canSurvive", out);
    }
}
