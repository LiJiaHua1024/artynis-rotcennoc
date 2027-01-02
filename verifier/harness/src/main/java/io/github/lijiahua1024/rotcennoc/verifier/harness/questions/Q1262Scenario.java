package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.PoweredRailBlock;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.RailShape;

/**
 * Q1262: {@code net/minecraft/world/level/block/PoweredRailBlock#m_6843_} (rotate).
 *
 * <p>Covers {@code patches/net/minecraft/world/level/block/PoweredRailBlock.java.patch#5.1} (MC-196102):
 * preserves {@code NORTH_SOUTH} and {@code EAST_WEST} rail shapes under {@link Rotation#CLOCKWISE_180}.
 */
public final class Q1262Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q1262";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        record(ctx, "ns_180", RailShape.NORTH_SOUTH, Rotation.CLOCKWISE_180);
        record(ctx, "ew_180", RailShape.EAST_WEST, Rotation.CLOCKWISE_180);
        record(ctx, "ns_cw90", RailShape.NORTH_SOUTH, Rotation.CLOCKWISE_90);
        record(ctx, "ns_ccw90", RailShape.NORTH_SOUTH, Rotation.COUNTERCLOCKWISE_90);
    }

    private static void record(ScenarioContext ctx, String caseName, RailShape shape, Rotation rotation) {
        BlockState state = Blocks.POWERED_RAIL.defaultBlockState().setValue(PoweredRailBlock.SHAPE, shape);
        BlockState rotated = state.rotate(rotation);
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("shapeAfter", rotated.getValue(PoweredRailBlock.SHAPE).name());
        ctx.recordReturn("PoweredRailBlock.rotate", out);
    }
}
