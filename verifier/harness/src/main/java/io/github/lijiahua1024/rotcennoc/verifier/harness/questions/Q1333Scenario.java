package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestBlockEntity;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;

/**
 * Q1333: {@code net/minecraft/world/level/chunk/LevelChunk#m_142170_} (addAndRegisterBlockEntity).
 *
 * <p>Covers {@code patches/net/minecraft/world/level/chunk/LevelChunk.java.patch#6.1}:
 * invoking {@code blockEntity.onLoad()} when adding and registering a block entity into a loaded chunk.
 */
public final class Q1333Scenario implements QuestionScenario {
    private static final BlockPos BE_POS = QuestionArena.ORIGIN;

    @Override
    public String questionId() {
        return "Q1333";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        BlockState state = TestMod.TEST_ENTITY_BLOCK.get().defaultBlockState();
        final int[] onLoadCount = new int[]{0};
        final boolean[] hadLevelDuringOnLoad = new boolean[]{false};
        final boolean[] removedDuringOnLoad = new boolean[]{false};

        try {
            level.setBlock(BE_POS, state, 3);
            LevelChunk chunk = level.getChunkAt(BE_POS);
            chunk.removeBlockEntity(BE_POS);

            TestBlockEntity customBe = new TestBlockEntity(BE_POS, state) {
                @Override
                public void onLoad() {
                    super.onLoad();
                    onLoadCount[0]++;
                    hadLevelDuringOnLoad[0] = (getLevel() == level);
                    removedDuringOnLoad[0] = isRemoved();
                }
            };

            int beforeCount = onLoadCount[0];
            chunk.addAndRegisterBlockEntity(customBe);

            JsonObject out = new JsonObject();
            out.addProperty("chunkInLevel", chunk.isInLevel());
            out.addProperty("onLoadCountBefore", beforeCount);
            out.addProperty("onLoadCountAfter", onLoadCount[0]);
            out.addProperty("hadLevelDuringOnLoad", hadLevelDuringOnLoad[0]);
            out.addProperty("removedDuringOnLoad", removedDuringOnLoad[0]);
            out.addProperty("storedSameInstance", chunk.getBlockEntities().get(BE_POS) == customBe);
            ctx.recordReturn("LevelChunk.addAndRegisterBlockEntity", out);
        } finally {
            level.setBlock(BE_POS, Blocks.AIR.defaultBlockState(), 3);
        }
    }
}
