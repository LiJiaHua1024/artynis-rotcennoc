package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.LegacyRandomSource;
import net.minecraft.world.level.material.Fluids;

/**
 * Q1368: {@code net/minecraft/world/level/material/LavaFluid#m_76227_} (hasFlammableNeighbours).
 *
 * <p>Covers {@code patches/net/minecraft/world/level/material/LavaFluid.java.patch#3.1} and the
 * Forge-added helper {@code isFlammable(LevelReader, BlockPos, Direction)}, including:
 * <ul>
 *   <li>{@code ignitedByLava() == true && isFlammable(...) == false} (crafting table: vanilla ignites, Forge does not)</li>
 *   <li>{@code ignitedByLava() == true && isFlammable(...) == true} (oak planks: both ignite)</li>
 *   <li>{@code ignitedByLava() == false} (stone: neither ignites)</li>
 *   <li>{@code pos.getY() < minBuildHeight}, {@code pos.getY() >= maxBuildHeight}, and unloaded neighbor chunk</li>
 * </ul>
 */
public final class Q1368Scenario implements QuestionScenario {
    private static final BlockPos LAVA_POS = QuestionArena.ORIGIN;
    private static final BlockPos AIR_POS = LAVA_POS.above();
    private static final int FAR_CHUNK_X = 3000;
    private static final int FAR_CHUNK_Z = 3000;

    @Override
    public String questionId() {
        return "Q1368";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        GameRules.BooleanValue fireTickRule = server.getGameRules().getRule(GameRules.RULE_DOFIRETICK);
        boolean prevFireTick = fireTickRule.get();
        fireTickRule.set(true, server);

        BlockPos minPos = new BlockPos(LAVA_POS.getX(), level.getMinBuildHeight(), LAVA_POS.getZ());
        BlockPos maxPos = new BlockPos(LAVA_POS.getX(), level.getMaxBuildHeight() - 1, LAVA_POS.getZ());
        BlockState savedMin = level.getBlockState(minPos);
        BlockState savedMax = level.getBlockState(maxPos);

        RandomSource fixedOne = new LegacyRandomSource(1368L) {
            @Override
            public int nextInt(int bound) {
                return bound <= 1 ? 0 : 1;
            }
        };

        try {
            // Case 1: CRAFTING_TABLE has ignitedByLava=true but FireBlock flammability=0 (isFlammable=false).
            runArenaCase(level, ctx, "crafting_table_ignited_not_flammable",
                    Blocks.CRAFTING_TABLE.defaultBlockState(), fixedOne);

            // Case 2: OAK_PLANKS has ignitedByLava=true and isFlammable=true.
            runArenaCase(level, ctx, "oak_planks_flammable",
                    Blocks.OAK_PLANKS.defaultBlockState(), fixedOne);

            // Case 3: STONE has ignitedByLava=false.
            runArenaCase(level, ctx, "stone_non_flammable",
                    Blocks.STONE.defaultBlockState(), fixedOne);

            // Case 4: minBuildHeight -> Direction.DOWN checks y = minBuildHeight - 1 (< minBuildHeight).
            level.setBlock(minPos, Blocks.AIR.defaultBlockState(), 3);
            Fluids.LAVA.defaultFluidState().randomTick(level, minPos.below(), fixedOne);
            recordBlockResult(level, ctx, "below_min_build_height", minPos);
            level.setBlock(minPos, savedMin, 3);

            // Case 5: maxBuildHeight - 1 -> Direction.UP checks y = maxBuildHeight (>= maxBuildHeight).
            level.setBlock(maxPos, Blocks.AIR.defaultBlockState(), 3);
            Fluids.LAVA.defaultFluidState().randomTick(level, maxPos.below(), fixedOne);
            recordBlockResult(level, ctx, "at_max_build_height", maxPos);
            level.setBlock(maxPos, savedMax, 3);

            // Case 6: East edge of a single freshly loaded FULL chunk -> EAST neighbor is in an unloaded chunk.
            level.getChunk(FAR_CHUNK_X, FAR_CHUNK_Z);
            BlockPos edgePos = new BlockPos(FAR_CHUNK_X * 16 + 15, 310, FAR_CHUNK_Z * 16 + 8);
            boolean selfLoaded = level.hasChunk(FAR_CHUNK_X, FAR_CHUNK_Z);
            boolean eastLoaded = level.hasChunk(FAR_CHUNK_X + 1, FAR_CHUNK_Z);
            Fluids.LAVA.defaultFluidState().randomTick(level, edgePos.below(), fixedOne);
            JsonObject edgeOut = new JsonObject();
            edgeOut.addProperty("case", "unloaded_neighbor_chunk");
            edgeOut.addProperty("selfLoaded", selfLoaded);
            edgeOut.addProperty("eastLoaded", eastLoaded);
            edgeOut.addProperty("resultBlock", BuiltInRegistries.BLOCK.getKey(level.getBlockState(edgePos).getBlock()).toString());
            ctx.recordReturn("LavaFluid.hasFlammableNeighbours", edgeOut);
        } finally {
            fireTickRule.set(prevFireTick, server);
            level.setBlock(minPos, savedMin, 3);
            level.setBlock(maxPos, savedMax, 3);
            clearArenaCluster(level);
        }
    }

    private static void runArenaCase(ServerLevel level, ScenarioContext ctx, String caseName,
                                     BlockState eastState, RandomSource fixedOne) {
        level.setBlock(AIR_POS, Blocks.AIR.defaultBlockState(), 3);
        for (Direction dir : Direction.values()) {
            BlockPos neighbor = AIR_POS.relative(dir);
            if (dir == Direction.EAST) {
                level.setBlock(neighbor, eastState, 3);
            } else {
                level.setBlock(neighbor, Blocks.STONE.defaultBlockState(), 3);
            }
        }
        Fluids.LAVA.defaultFluidState().randomTick(level, LAVA_POS, fixedOne);
        recordBlockResult(level, ctx, caseName, AIR_POS);
        level.setBlock(AIR_POS, Blocks.AIR.defaultBlockState(), 3);
    }

    private static void recordBlockResult(ServerLevel level, ScenarioContext ctx, String caseName, BlockPos pos) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("resultBlock", BuiltInRegistries.BLOCK.getKey(level.getBlockState(pos).getBlock()).toString());
        ctx.recordReturn("LavaFluid.hasFlammableNeighbours", out);
    }

    private static void clearArenaCluster(ServerLevel level) {
        level.setBlock(AIR_POS, Blocks.AIR.defaultBlockState(), 3);
        for (Direction dir : Direction.values()) {
            level.setBlock(AIR_POS.relative(dir), Blocks.AIR.defaultBlockState(), 3);
        }
        level.setBlock(LAVA_POS.below(), Blocks.STONE.defaultBlockState(), 3);
    }
}
