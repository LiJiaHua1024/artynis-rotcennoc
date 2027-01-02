package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestHooks;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SaplingBlock;
import net.minecraft.world.level.levelgen.LegacyRandomSource;

/**
 * Q1269: {@code net/minecraft/world/level/block/SaplingBlock#m_213898_} (randomTick).
 *
 * <p>Covers {@code patches/net/minecraft/world/level/block/SaplingBlock.java.patch#1.1}:
 * {@code if (!level.isAreaLoaded(pos, 1)) return;} prevents checking neighbor light or advancing growth
 * when a neighboring chunk is unloaded.
 */
public final class Q1269Scenario implements QuestionScenario {
    // x=60000 is on a chunk boundary (60000 = 3750 * 16), so pos.west() is in chunk 3749.
    private static final BlockPos EDGE_POS = new BlockPos(60000, 200, 60000);
    private static final BlockPos LOADED_POS = QuestionArena.ORIGIN;

    @Override
    public String questionId() {
        return "Q1269";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        SaplingBlock sapling = (SaplingBlock) Blocks.OAK_SAPLING;
        final String[] currentCase = new String[]{""};
        try (QuestionArena.TestHookScope hooks = QuestionArena.testHooks(ctx, () -> currentCase[0])) {
            // Case 1: unloaded chunk at (60000, 200, 60000) -> Forge returns before calling random.nextInt(7).
            currentCase[0] = "unloaded_edge";
            // Load only chunk (3750, 3750) at FULL so EDGE_POS.above() has sky light >= 9 while west neighbor stays unloaded.
            level.getChunk(EDGE_POS.getX() >> 4, EDGE_POS.getZ() >> 4);
            RandomSource spy1 = createSpyRandom(1L);
            boolean areaLoaded1 = level.isAreaLoaded(EDGE_POS, 1);
            sapling.randomTick(sapling.defaultBlockState(), level, EDGE_POS, spy1);
            JsonObject edgeOut = new JsonObject();
            edgeOut.addProperty("case", currentCase[0]);
            edgeOut.addProperty("areaLoaded", areaLoaded1);
            ctx.recordReturn("SaplingBlock.randomTick", edgeOut);

            // Case 2: fully loaded arena position -> covers isAreaLoaded true branch.
            currentCase[0] = "loaded_pos";
            level.setBlock(LOADED_POS, sapling.defaultBlockState(), 3);
            try {
                RandomSource spy2 = createSpyRandom(1L);
                sapling.randomTick(sapling.defaultBlockState(), level, LOADED_POS, spy2);
                JsonObject loadedOut = new JsonObject();
                loadedOut.addProperty("case", currentCase[0]);
                loadedOut.addProperty("areaLoaded", level.isAreaLoaded(LOADED_POS, 1));
                ctx.recordReturn("SaplingBlock.randomTick", loadedOut);
            } finally {
                level.setBlock(LOADED_POS, Blocks.AIR.defaultBlockState(), 3);
            }
        }
    }

    private static RandomSource createSpyRandom(long seed) {
        return new LegacyRandomSource(seed) {
            @Override
            public int nextInt(int bound) {
                TestHooks.emit("Q1269.nextInt", "bound", bound);
                return 1; // non-zero so no tree is grown or neighbor chunk modified
            }
        };
    }
}
