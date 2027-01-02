package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import com.mojang.datafixers.util.Pair;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;

/**
 * Q0573: {@code net/minecraft/server/level/ServerLevel#m_8714_} (tickChunk).
 *
 * <p>Covers {@code patches/net/minecraft/server/level/ServerLevel.java.patch#6.1}:
 * guarding {@code biome.shouldFreeze} with {@code this.isAreaLoaded(pos, 1)}.
 */
public final class Q0573Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0573";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        boolean origRaining = level.isRaining();
        boolean origThundering = level.isThundering();
        try {
            Pair<BlockPos, Holder<Biome>> found = level.findClosestBiome3d(
                    holder -> holder.value().coldEnoughToSnow(new BlockPos(0, 128, 0)),
                    QuestionArena.ORIGIN, 3200, 32, 64);
            if (found == null) {
                JsonObject out = new JsonObject();
                out.addProperty("foundColdBiome", false);
                ctx.recordReturn("ServerLevel.tickChunk", out);
                return;
            }
            BlockPos coldPos = found.getFirst();
            int cx = coldPos.getX() >> 4;
            int cz = coldPos.getZ() >> 4;
            LevelChunk chunk = level.getChunk(cx, cz);

            // Track neighbors that are not loaded before tickChunk.
            int[][] dirs = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
            boolean[] wasLoaded = new boolean[4];
            int minX = cx << 4;
            int minZ = cz << 4;
            for (int d = 0; d < 4; d++) {
                wasLoaded[d] = level.getChunkSource().getChunkNow(cx + dirs[d][0], cz + dirs[d][1]) != null;
            }
            // Place surface water along chunk edges so shouldFreeze checks neighbors across chunk boundary.
            for (int i = 0; i < 16; i++) {
                placeEdgeWater(level, chunk, minX + i, minZ);
                placeEdgeWater(level, chunk, minX + i, minZ + 15);
                placeEdgeWater(level, chunk, minX, minZ + i);
                placeEdgeWater(level, chunk, minX + 15, minZ + i);
            }

            level.setWeatherParameters(0, 600, true, false);
            for (int t = 0; t < 200; t++) {
                level.tickChunk(chunk, 0);
            }

            int newlyLoadedNeighbors = 0;
            for (int d = 0; d < 4; d++) {
                if (!wasLoaded[d] && level.getChunkSource().getChunkNow(cx + dirs[d][0], cz + dirs[d][1]) != null) {
                    newlyLoadedNeighbors++;
                }
            }
            JsonObject out = new JsonObject();
            out.addProperty("foundColdBiome", true);
            out.addProperty("newlyLoadedNeighbors", newlyLoadedNeighbors);
            ctx.recordReturn("ServerLevel.tickChunk", out);
        } finally {
            if (origRaining) {
                level.setWeatherParameters(0, 6000, true, origThundering);
            } else {
                level.setWeatherParameters(6000, 0, false, false);
            }
        }
    }

    private static void placeEdgeWater(ServerLevel level, LevelChunk chunk, int x, int z) {
        int y = chunk.getHeight(Heightmap.Types.MOTION_BLOCKING, x & 15, z & 15);
        level.setBlock(new BlockPos(x, y, z), Blocks.WATER.defaultBlockState(), 2);
    }
}
