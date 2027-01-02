package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Q1275: {@code net/minecraft/world/level/block/SpreadingSnowyDirtBlock#m_213898_} (randomTick).
 *
 * <p>Covers {@code patches/net/minecraft/world/level/block/SpreadingSnowyDirtBlock.java.patch#1.1}
 * ({@code isAreaLoaded(pos, 1)}) and {@code #1.2} ({@code isAreaLoaded(pos, 3)}).
 */
public final class Q1275Scenario implements QuestionScenario {
    private static final ChunkPos LOADED_CHUNK = new ChunkPos(6400, 6400);
    private static final ChunkPos UNLOADED_NEIGHBOR = new ChunkPos(6399, 6400);
    private static final ChunkPos CENTER_CHUNK = new ChunkPos(6410, 6410);
    private static final BlockPos EDGE_POS = new BlockPos(LOADED_CHUNK.getMinBlockX(), 100, LOADED_CHUNK.getMinBlockZ() + 8);
    private static final BlockPos NEAR_EDGE_POS = new BlockPos(LOADED_CHUNK.getMinBlockX() + 2, 100, LOADED_CHUNK.getMinBlockZ() + 8);
    private static final BlockPos SPREAD_TARGET = NEAR_EDGE_POS.east();
    private static final BlockPos CENTER_DECAY_POS = new BlockPos(CENTER_CHUNK.getMinBlockX() + 8, 100, CENTER_CHUNK.getMinBlockZ() + 8);
    private static final BlockPos CENTER_SPREAD_POS = new BlockPos(CENTER_CHUNK.getMinBlockX() + 8, 100, CENTER_CHUNK.getMinBlockZ() + 12);
    private static final BlockPos CENTER_TARGET_POS = CENTER_SPREAD_POS.east();

    @Override
    public String questionId() {
        return "Q1275";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        level.getChunk(LOADED_CHUNK.x, LOADED_CHUNK.z);
        boolean neighborUnloaded = level.getChunkSource().getChunkNow(UNLOADED_NEIGHBOR.x, UNLOADED_NEIGHBOR.z) == null;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                level.getChunk(CENTER_CHUNK.x + dx, CENTER_CHUNK.z + dz);
            }
        }

        BlockState grassState = Blocks.GRASS_BLOCK.defaultBlockState();
        try {
            // Case 1 (#1.1): !canBeGrass (stone above) at chunk edge -> isAreaLoaded(pos, 1) is false.
            level.setBlock(EDGE_POS, grassState, Block.UPDATE_CLIENTS);
            level.setBlock(EDGE_POS.above(), Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS);
            grassState.randomTick(level, EDGE_POS, RandomSource.create(1L));

            JsonObject out1 = new JsonObject();
            out1.addProperty("case", "edge_decay_blocked");
            out1.addProperty("neighborUnloaded", neighborUnloaded);
            out1.addProperty("blockAfter", BuiltInRegistries.BLOCK.getKey(level.getBlockState(EDGE_POS).getBlock()).toString());
            ctx.recordReturn("SpreadingSnowyDirtBlock.randomTick", out1);

            // Case 2 (#1.2): canBeGrass is true (open sky at y=100) 2 blocks from edge -> isAreaLoaded(pos, 3) is false.
            level.setBlock(NEAR_EDGE_POS, grassState, Block.UPDATE_CLIENTS);
            level.setBlock(NEAR_EDGE_POS.above(), Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            level.setBlock(SPREAD_TARGET, Blocks.DIRT.defaultBlockState(), Block.UPDATE_CLIENTS);
            level.setBlock(SPREAD_TARGET.above(), Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            RandomSource rngEdge = RandomSource.create(42L);
            for (int i = 0; i < 64; i++) {
                grassState.randomTick(level, NEAR_EDGE_POS, rngEdge);
            }

            JsonObject out2 = new JsonObject();
            out2.addProperty("case", "near_edge_spread_blocked");
            out2.addProperty("targetAfter", BuiltInRegistries.BLOCK.getKey(level.getBlockState(SPREAD_TARGET).getBlock()).toString());
            ctx.recordReturn("SpreadingSnowyDirtBlock.randomTick", out2);

            // Case 3: loaded 3x3 chunk area, !canBeGrass -> decays to dirt (branch#1 notTaken).
            level.setBlock(CENTER_DECAY_POS, grassState, Block.UPDATE_CLIENTS);
            level.setBlock(CENTER_DECAY_POS.above(), Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS);
            grassState.randomTick(level, CENTER_DECAY_POS, RandomSource.create(2L));

            JsonObject out3 = new JsonObject();
            out3.addProperty("case", "loaded_decay_allowed");
            out3.addProperty("blockAfter", BuiltInRegistries.BLOCK.getKey(level.getBlockState(CENTER_DECAY_POS).getBlock()).toString());
            ctx.recordReturn("SpreadingSnowyDirtBlock.randomTick", out3);

            // Case 4: loaded 3x3 chunk area, canBeGrass -> isAreaLoaded(pos, 3) is true (branch#2 notTaken).
            level.setBlock(CENTER_SPREAD_POS, grassState, Block.UPDATE_CLIENTS);
            level.setBlock(CENTER_SPREAD_POS.above(), Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            level.setBlock(CENTER_TARGET_POS, Blocks.DIRT.defaultBlockState(), Block.UPDATE_CLIENTS);
            level.setBlock(CENTER_TARGET_POS.above(), Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            RandomSource rngCenter = RandomSource.create(42L);
            for (int i = 0; i < 64; i++) {
                grassState.randomTick(level, CENTER_SPREAD_POS, rngCenter);
            }

            JsonObject out4 = new JsonObject();
            out4.addProperty("case", "loaded_spread_allowed");
            out4.addProperty("targetAfter", BuiltInRegistries.BLOCK.getKey(level.getBlockState(CENTER_TARGET_POS).getBlock()).toString());
            ctx.recordReturn("SpreadingSnowyDirtBlock.randomTick", out4);
        } finally {
            level.setBlock(EDGE_POS.above(), Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            level.setBlock(EDGE_POS, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            level.setBlock(NEAR_EDGE_POS, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            level.setBlock(SPREAD_TARGET, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            level.setBlock(CENTER_DECAY_POS.above(), Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            level.setBlock(CENTER_DECAY_POS, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            level.setBlock(CENTER_SPREAD_POS, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            level.setBlock(CENTER_TARGET_POS, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
        }
    }
}