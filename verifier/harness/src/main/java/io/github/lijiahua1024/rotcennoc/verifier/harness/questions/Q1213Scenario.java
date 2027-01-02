package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Q1213: {@code net/minecraft/world/level/block/ChorusPlantBlock#m_7898_} (canSurvive).
 *
 * <p>Covers {@code ChorusPlantBlock.java.patch#3.1} and {@code #3.2}: checking
 * {@code Tags.Blocks.CHORUS_ADDITIONALLY_GROWS_ON}. Note that base Forge ships this tag empty
 * without a datapack populating it.
 */
public final class Q1213Scenario implements QuestionScenario {
    private static final BlockPos POS = QuestionArena.ORIGIN;

    @Override
    public String questionId() {
        return "Q1213";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        try {
            probe(ctx, level, "end_stone", Blocks.END_STONE.defaultBlockState(), Blocks.AIR.defaultBlockState());
            probe(ctx, level, "stone", Blocks.STONE.defaultBlockState(), Blocks.AIR.defaultBlockState());
            probe(ctx, level, "side_plant_on_end_stone", Blocks.AIR.defaultBlockState(), Blocks.END_STONE.defaultBlockState());
        } finally {
            level.setBlock(POS, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            level.setBlock(POS.below(), Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS);
            level.setBlock(POS.east(), Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            level.setBlock(POS.east().below(), Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS);
        }
    }

    private static void probe(ScenarioContext ctx, ServerLevel level, String caseName,
                              BlockState below, BlockState eastBelow) {
        level.setBlock(POS, Blocks.CHORUS_PLANT.defaultBlockState(), Block.UPDATE_CLIENTS);
        level.setBlock(POS.below(), below, Block.UPDATE_CLIENTS);
        level.setBlock(POS.east(), Blocks.CHORUS_PLANT.defaultBlockState(), Block.UPDATE_CLIENTS);
        level.setBlock(POS.east().below(), eastBelow, Block.UPDATE_CLIENTS);

        BlockState state = level.getBlockState(POS);
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("canSurvive", state.canSurvive(level, POS));
        ctx.recordReturn("ChorusPlantBlock.canSurvive", out);
    }
}
