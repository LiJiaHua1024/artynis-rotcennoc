package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RailBlock;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.RailShape;

/**
 * Q1265: {@code net/minecraft/world/level/block/RailBlock#m_6843_} (rotate).
 *
 * <p>Covers {@code RailBlock.java.patch#1.1}: MC-196102 fix returning straight rail shapes
 * ({@link RailShape#NORTH_SOUTH} and {@link RailShape#EAST_WEST}) unchanged under
 * {@link Rotation#CLOCKWISE_180}.
 */
public final class Q1265Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q1265";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        JsonArray results = new JsonArray();
        for (Rotation rotation : Rotation.values()) {
            for (RailShape shape : RailShape.values()) {
                BlockState in = Blocks.RAIL.defaultBlockState().setValue(RailBlock.SHAPE, shape);
                BlockState out = in.rotate(rotation);
                JsonObject row = new JsonObject();
                row.addProperty("rotation", rotation.name());
                row.addProperty("shapeIn", shape.name());
                row.addProperty("shapeOut", out.getValue(RailBlock.SHAPE).name());
                results.add(row);
            }
        }
        JsonObject payload = new JsonObject();
        payload.add("results", results);
        ctx.recordReturn("RailBlock.rotate", payload);
    }
}
