package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.BeehiveBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Q1191: {@code net/minecraft/world/level/block/BeehiveBlock#m_6843_} (rotate).
 *
 * <p>Covers {@code patches/net/minecraft/world/level/block/BeehiveBlock.java.patch#1.1}:
 * rotating {@code BeehiveBlock.FACING} by the requested {@link Rotation}.
 */
public final class Q1191Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q1191";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        BlockState north = Blocks.BEEHIVE.defaultBlockState().setValue(BeehiveBlock.FACING, Direction.NORTH);
        for (Rotation rotation : Rotation.values()) {
            BlockState rotated = north.rotate(rotation);
            JsonObject out = new JsonObject();
            out.addProperty("rotation", rotation.name());
            out.addProperty("facing", rotated.getValue(BeehiveBlock.FACING).name());
            ctx.recordReturn("BeehiveBlock.rotate", out);
        }
    }
}
