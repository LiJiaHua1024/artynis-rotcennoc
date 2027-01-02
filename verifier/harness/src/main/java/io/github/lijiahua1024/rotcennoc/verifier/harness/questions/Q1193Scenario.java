package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.IdMapper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.registries.GameData;

/**
 * Q1193: {@code net/minecraft/world/level/block/Block#<clinit>}.
 *
 * <p>Covers {@code Block.java.patch#1.2}: initializing {@link Block#BLOCK_STATE_REGISTRY}
 * from {@link GameData#getBlockStateIDMap()} instead of a standalone {@code new IdMapper<>()}.
 */
public final class Q1193Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q1193";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        IdMapper<BlockState> gameDataMap = GameData.getBlockStateIDMap();
        BlockState testBlockState = TestMod.TEST_BREAK_BLOCK.get().defaultBlockState();
        BlockState stoneState = Blocks.STONE.defaultBlockState();

        int gameDataTestId = gameDataMap.getId(testBlockState);
        int blockRegTestId = Block.BLOCK_STATE_REGISTRY.getId(testBlockState);
        int gameDataStoneId = gameDataMap.getId(stoneState);
        int blockGetIdTest = Block.getId(testBlockState);
        int blockGetIdStone = Block.getId(stoneState);

        JsonObject out = new JsonObject();
        out.addProperty("sameMapperInstance", Block.BLOCK_STATE_REGISTRY == gameDataMap);
        out.addProperty("gameDataHasTestBlock", gameDataTestId >= 0);
        out.addProperty("blockRegHasTestBlock", blockRegTestId >= 0);
        out.addProperty("testBlockIdMatches", blockRegTestId == gameDataTestId && gameDataTestId >= 0);
        out.addProperty("blockGetIdTestMatches", blockGetIdTest == gameDataTestId && gameDataTestId >= 0);
        out.addProperty("stateByIdMatchesTestBlock", Block.stateById(gameDataTestId) == testBlockState);
        out.addProperty("stoneIdMatches", blockGetIdStone == gameDataStoneId && gameDataStoneId >= 0);
        out.addProperty("sizeMatches", Block.BLOCK_STATE_REGISTRY.size() == gameDataMap.size()
                && Block.BLOCK_STATE_REGISTRY.size() > 0);
        ctx.recordReturn("Block.BLOCK_STATE_REGISTRY", out);
    }
}
