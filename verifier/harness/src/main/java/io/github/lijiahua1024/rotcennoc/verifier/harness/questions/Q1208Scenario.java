package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.ChestType;

/**
 * Q1208: {@code net/minecraft/world/level/block/ChestBlock#m_6943_} (mirror).
 *
 * <p>Covers {@code patches/net/minecraft/world/level/block/ChestBlock.java.patch#1.1}:
 * flipping {@code ChestType} when {@code mirror != Mirror.NONE}.
 */
public final class Q1208Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q1208";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        BlockState leftChest = Blocks.CHEST.defaultBlockState()
                .setValue(ChestBlock.FACING, Direction.NORTH)
                .setValue(ChestBlock.TYPE, ChestType.LEFT);

        recordCase(ctx, "mirror_none", leftChest.mirror(Mirror.NONE));
        recordCase(ctx, "mirror_left_right", leftChest.mirror(Mirror.LEFT_RIGHT));
        recordCase(ctx, "mirror_front_back", leftChest.mirror(Mirror.FRONT_BACK));
    }

    private static void recordCase(ScenarioContext ctx, String caseName, BlockState result) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("facing", result.getValue(ChestBlock.FACING).name());
        out.addProperty("chestType", result.getValue(ChestBlock.TYPE).name());
        ctx.recordReturn("ChestBlock.mirror", out);
    }
}
