package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.level.PathNavigationRegion;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.pathfinder.Node;
import net.minecraft.world.level.pathfinder.WalkNodeEvaluator;
import net.minecraftforge.common.ForgeMod;

import java.util.UUID;

/**
 * Q1370: {@code net/minecraft/world/level/pathfinder/WalkNodeEvaluator#m_255203_} (getMobJumpHeight).
 *
 * <p>Covers {@code patches/net/minecraft/world/level/pathfinder/WalkNodeEvaluator.java.patch#2.1}:
 * using {@code mob.getStepHeight()} instead of {@code mob.maxUpStep()}.
 */
public final class Q1370Scenario implements QuestionScenario {
    private static final UUID PIG_UUID = UUID.fromString("00000000-0000-4000-8000-000000001370");
    private static final BlockPos BASE = QuestionArena.ORIGIN;
    private static final BlockPos STEP_POS = BASE.east();

    @Override
    public String questionId() {
        return "Q1370";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Pig pig = new Pig(EntityType.PIG, level);
        pig.setUUID(PIG_UUID);
        pig.setPos(BASE.getX() + 0.5, BASE.getY(), BASE.getZ() + 0.5);
        level.setBlock(STEP_POS, Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS);
        level.setBlock(STEP_POS.above(), Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS);
        try {
            boolean boostedReachesTop = canStepToTwoBlockPillar(level, pig, 1.5D);
            boolean defaultReachesTop = canStepToTwoBlockPillar(level, pig, 0.0D);

            JsonObject out = new JsonObject();
            out.addProperty("boostedReachesTop", boostedReachesTop);
            out.addProperty("defaultReachesTop", defaultReachesTop);
            ctx.recordReturn("WalkNodeEvaluator.getMobJumpHeight", out);
        } finally {
            pig.discard();
            level.setBlock(STEP_POS, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            level.setBlock(STEP_POS.above(), Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
        }
    }

    private static boolean canStepToTwoBlockPillar(ServerLevel level, Pig pig, double extraStepHeight) {
        pig.getAttribute(ForgeMod.STEP_HEIGHT_ADDITION.get()).setBaseValue(extraStepHeight);
        WalkNodeEvaluator evaluator = new WalkNodeEvaluator();
        PathNavigationRegion region = new PathNavigationRegion(level, BASE.offset(-4, -2, -4), BASE.offset(4, 5, 4));
        evaluator.prepare(region, pig);
        Node start = evaluator.getStart();
        Node[] neighbors = new Node[32];
        int count = evaluator.getNeighbors(neighbors, start);
        for (int i = 0; i < count; i++) {
            Node n = neighbors[i];
            if (n.x == STEP_POS.getX() && n.z == STEP_POS.getZ() && n.y == STEP_POS.getY() + 2) {
                return true;
            }
        }
        return false;
    }
}
