package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.BeehiveBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Q1192: {@code net/minecraft/world/level/block/BeehiveBlock#m_6943_} (mirror).
 *
 * <p>Covers {@code patches/net/minecraft/world/level/block/BeehiveBlock.java.patch#1.1}:
 * overriding {@code mirror(state, mirror)} to rotate the {@code FACING} property.
 */
public final class Q1192Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q1192";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Direction[] facings = {Direction.NORTH, Direction.SOUTH, Direction.EAST, Direction.WEST};
        Mirror[] mirrors = {Mirror.NONE, Mirror.LEFT_RIGHT, Mirror.FRONT_BACK};
        for (Direction facing : facings) {
            BlockState base = Blocks.BEEHIVE.defaultBlockState().setValue(BeehiveBlock.FACING, facing);
            for (Mirror mirror : mirrors) {
                BlockState mirrored = base.mirror(mirror);
                JsonObject out = new JsonObject();
                out.addProperty("inputFacing", facing.getName());
                out.addProperty("mirror", mirror.name());
                out.addProperty("outputFacing", mirrored.getValue(BeehiveBlock.FACING).getName());
                ctx.recordReturn("BeehiveBlock.mirror", out);
            }
        }
    }
}
