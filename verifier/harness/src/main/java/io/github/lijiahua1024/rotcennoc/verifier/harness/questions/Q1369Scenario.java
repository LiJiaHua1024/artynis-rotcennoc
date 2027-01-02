package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestHooks;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.axolotl.Axolotl;
import net.minecraft.world.level.PathNavigationRegion;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.pathfinder.AmphibiousNodeEvaluator;
import net.minecraft.world.level.pathfinder.BlockPathTypes;
import net.minecraft.world.level.pathfinder.Node;

/**
 * Q1369: {@code net/minecraft/world/level/pathfinder/AmphibiousNodeEvaluator#m_6065_} (getNeighbors).
 *
 * <p>Covers {@code patches/net/minecraft/world/level/pathfinder/AmphibiousNodeEvaluator.java.patch#1.1}:
 * using {@code this.mob.getStepHeight()} instead of {@code this.mob.maxUpStep()}.
 */
public final class Q1369Scenario implements QuestionScenario {
    private static final BlockPos BASE = QuestionArena.ORIGIN;

    private static final class StepAxolotl extends Axolotl {
        StepAxolotl(ServerLevel level, boolean highStep) {
            super(EntityType.AXOLOTL, level);
            this.setMaxUpStep(1.0f);
            this.setSilent(highStep);
        }

        @Override
        public float getStepHeight() {
            return this.isSilent() ? 3.0f : 1.0f;
        }
    }

    private static final class ExposedEvaluator extends AmphibiousNodeEvaluator {
        ExposedEvaluator() {
            super(false);
        }

        @Override
        protected Node findAcceptedNode(int x, int y, int z, int verticalDeltaLimit,
                                        double nodeFloorLevel, Direction direction, BlockPathTypes pathType) {
            if (direction == Direction.UP || direction == Direction.DOWN) {
                TestHooks.emit("Q1369.findAcceptedNode",
                        "dir", direction.getSerializedName(),
                        "verticalDeltaLimit", verticalDeltaLimit);
            }
            return super.findAcceptedNode(x, y, z, verticalDeltaLimit, nodeFloorLevel, direction, pathType);
        }
    }

    @Override
    public String questionId() {
        return "Q1369";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        QuestionArena.clearArena(level);
        // Build a 2-block-tall step east of BASE so maxYStep=1 cannot step onto y+2, while stepHeight=3 can.
        level.setBlock(BASE.offset(1, 0, 0), Blocks.STONE.defaultBlockState(), 3);
        level.setBlock(BASE.offset(1, 1, 0), Blocks.STONE.defaultBlockState(), 3);

        final String[] currentCase = new String[]{""};
        try (QuestionArena.TestHookScope hooks = QuestionArena.testHooks(ctx, () -> currentCase[0])) {
            currentCase[0] = "high_step_height";
            runCase(level, "high_step_height", true, Blocks.AIR.defaultBlockState(), ctx);
            currentCase[0] = "normal_step_height";
            runCase(level, "normal_step_height", false, Blocks.AIR.defaultBlockState(), ctx);
            currentCase[0] = "honey_below";
            runCase(level, "honey_below", true, Blocks.HONEY_BLOCK.defaultBlockState(), ctx);
        } finally {
            level.setBlock(BASE.offset(1, 0, 0), Blocks.AIR.defaultBlockState(), 3);
            level.setBlock(BASE.offset(1, 1, 0), Blocks.AIR.defaultBlockState(), 3);
            level.setBlock(BASE.below(), Blocks.STONE.defaultBlockState(), 3);
            QuestionArena.clearArena(level);
        }
    }

    private static void runCase(ServerLevel level, String caseName, boolean highStep,
                                net.minecraft.world.level.block.state.BlockState belowState, ScenarioContext ctx) {
        level.setBlock(BASE.below(), belowState.isAir() ? Blocks.STONE.defaultBlockState() : belowState, 3);
        StepAxolotl mob = new StepAxolotl(level, highStep);
        mob.setPos(BASE.getX() + 0.5, BASE.getY(), BASE.getZ() + 0.5);
        mob.setOnGround(true);
        try {
            ExposedEvaluator eval = new ExposedEvaluator();
            PathNavigationRegion region = new PathNavigationRegion(
                    level, BASE.offset(-4, -2, -4), BASE.offset(4, 5, 4));
            eval.prepare(region, mob);
            Node origin = eval.getStart();
            Node[] neighbors = new Node[32];
            int count = eval.getNeighbors(neighbors, origin);
            boolean reachedHigh = false;
            int maxY = Integer.MIN_VALUE;
            for (int i = 0; i < count; i++) {
                Node n = neighbors[i];
                if (n != null) {
                    maxY = Math.max(maxY, n.y);
                    if (n.x == BASE.getX() + 1 && n.y >= BASE.getY() + 2 && n.z == BASE.getZ()) {
                        reachedHigh = true;
                    }
                }
            }
            eval.done();

            JsonObject out = new JsonObject();
            out.addProperty("case", caseName);
            out.addProperty("neighborCount", count);
            out.addProperty("reachedHighEast", reachedHigh);
            out.addProperty("maxNeighborRelY", maxY == Integer.MIN_VALUE ? -999 : (maxY - BASE.getY()));
            ctx.recordReturn("AmphibiousNodeEvaluator.getNeighbors", out);
        } finally {
            mob.discard();
        }
    }
}
