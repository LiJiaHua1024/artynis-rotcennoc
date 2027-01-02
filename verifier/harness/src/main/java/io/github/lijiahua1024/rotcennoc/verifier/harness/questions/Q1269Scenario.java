package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SaplingBlock;

/**
 * Q1269: {@code net/minecraft/world/level/block/SaplingBlock#m_213898_} (randomTick).
 *
 * <p>Covers {@code patches/net/minecraft/world/level/block/SaplingBlock.java.patch#1.1}:
 * {@code if (!level.isAreaLoaded(pos, 1)) return;} prevents loading unloaded neighbor chunks.
 */
public final class Q1269Scenario implements QuestionScenario {
    private static final BlockPos UNLOADED_POS = new BlockPos(50000, 100, 50000);
    private static final BlockPos LOADED_POS = QuestionArena.ORIGIN;

    @Override
    public String questionId() {
        return "Q1269";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        SaplingBlock sapling = (SaplingBlock) Blocks.OAK_SAPLING;

        // Case 1: unloaded position -> Forge returns immediately without loading chunk; vanilla loads it.
        boolean loadedBefore = level.isLoaded(UNLOADED_POS);
        sapling.randomTick(sapling.defaultBlockState(), level, UNLOADED_POS, RandomSource.create(1L));
        boolean loadedAfter = level.isLoaded(UNLOADED_POS);
        JsonObject unloadedOut = new JsonObject();
        unloadedOut.addProperty("case", "unloaded_pos");
        unloadedOut.addProperty("loadedBefore", loadedBefore);
        unloadedOut.addProperty("loadedAfter", loadedAfter);
        ctx.recordReturn("SaplingBlock.randomTick", unloadedOut);

        // Case 2: loaded position -> covers isAreaLoaded true branch.
        level.setBlock(LOADED_POS, sapling.defaultBlockState(), 3);
        try {
            sapling.randomTick(sapling.defaultBlockState(), level, LOADED_POS, RandomSource.create(1L));
            JsonObject loadedOut = new JsonObject();
            loadedOut.addProperty("case", "loaded_pos");
            loadedOut.addProperty("areaLoaded", level.isAreaLoaded(LOADED_POS, 1));
            ctx.recordReturn("SaplingBlock.randomTick", loadedOut);
        } finally {
            level.setBlock(LOADED_POS, Blocks.AIR.defaultBlockState(), 3);
        }
    }
}
