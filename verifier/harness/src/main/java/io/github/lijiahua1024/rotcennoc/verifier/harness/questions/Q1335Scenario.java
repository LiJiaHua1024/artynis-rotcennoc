package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestBlockEntity;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.LevelChunk;

/**
 * Q1335: {@code net/minecraft/world/level/chunk/LevelChunk#m_187957_} (clearAllBlockEntities).
 *
 * <p>Covers {@code LevelChunk.java.patch#9.1}: calling
 * {@code BlockEntity#onChunkUnloaded()} for each block entity before removing and clearing them.
 */
public final class Q1335Scenario implements QuestionScenario {
    private static final ChunkPos TEST_CHUNK_POS = new ChunkPos(900, 900);
    private static final BlockPos BE_POS = TEST_CHUNK_POS.getBlockAt(1, 100, 1);

    @Override
    public String questionId() {
        return "Q1335";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        final int[] unloadedCalls = new int[]{0};
        final int[] removedCalls = new int[]{0};

        LevelChunk chunk = new LevelChunk(level, TEST_CHUNK_POS);
        TestBlockEntity be = new TestBlockEntity(BE_POS, TestMod.TEST_ENTITY_BLOCK.get().defaultBlockState()) {
            @Override
            public void onChunkUnloaded() {
                unloadedCalls[0]++;
                super.onChunkUnloaded();
            }

            @Override
            public void setRemoved() {
                removedCalls[0]++;
                super.setRemoved();
            }
        };
        chunk.setBlockState(BE_POS, TestMod.TEST_ENTITY_BLOCK.get().defaultBlockState(), false);
        chunk.setBlockEntity(be);
        chunk.clearAllBlockEntities();

        JsonObject out = new JsonObject();
        out.addProperty("unloadedCalls", unloadedCalls[0]);
        out.addProperty("removedCalls", removedCalls[0]);
        out.addProperty("remainingBlockEntities", chunk.getBlockEntities().size());
        ctx.recordReturn("LevelChunk.clearAllBlockEntities", out);
    }
}
