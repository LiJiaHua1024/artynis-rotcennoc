package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DetectorRailBlock;
import net.minecraft.world.level.block.state.BlockBehaviour;

/**
 * Q1222: {@code net/minecraft/world/level/block/DetectorRailBlock#<init>}.
 *
 * <p>Covers {@code DetectorRailBlock.java.patch#1.1}: delegating default state setup in the
 * constructor to overridable {@code registerDefaultState()}.
 */
public final class Q1222Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q1222";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        final int[] hookCalls = new int[]{0};
        DetectorRailBlock custom = new DetectorRailBlock(BlockBehaviour.Properties.copy(Blocks.DETECTOR_RAIL)) {
            @Override
            protected void registerDefaultState() {
                hookCalls[0]++;
                super.registerDefaultState();
            }
        };

        JsonObject out = new JsonObject();
        out.addProperty("hookCalls", hookCalls[0]);
        out.addProperty("defaultPowered", custom.defaultBlockState().getValue(DetectorRailBlock.POWERED));
        ctx.recordReturn("DetectorRailBlock.<init>", out);
    }
}
