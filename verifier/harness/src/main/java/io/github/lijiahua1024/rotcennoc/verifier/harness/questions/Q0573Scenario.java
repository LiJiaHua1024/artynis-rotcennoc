package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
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
            // Flat verifier worlds only contain plains, so pick a far chunk with unloaded neighbors
            // and paint its biomes to SNOWY_PLAINS instead of searching with findClosestBiome3d.
            int cx = 300;
            int cz = 300;
            int[][] dirs = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
            while (anyNeighborLoaded(level, cx, cz, dirs)) {
                cx += 4;
            }
            LevelChunk chunk = level.getChunk(cx, cz);
            Holder<Biome> snowy = level.registryAccess()
                    .registryOrThrow(Registries.BIOME)
                    .getHolderOrThrow(Biomes.SNOWY_PLAINS);
            chunk.fillBiomesFromNoise((x, y, z, sampler) -> snowy, level.getChunkSource().randomState().sampler());

            int minX = cx << 4;
            int minZ = cz << 4;
            // Place surface water along chunk edges so shouldFreeze checks neighbors across the chunk boundary.
            for (int i = 0; i < 16; i++) {
                placeEdgeWater(level, chunk, minX + i, minZ);
                placeEdgeWater(level, chunk, minX + i, minZ + 15);
                placeEdgeWater(level, chunk, minX, minZ + i);
                placeEdgeWater(level, chunk, minX + 15, minZ + i);
            }

            boolean[] wasLoaded = new boolean[4];
            for (int d = 0; d < 4; d++) {
                wasLoaded[d] = level.getChunkSource().getChunkNow(cx + dirs[d][0], cz + dirs[d][1]) != null;
            }

            level.setWeatherParameters(0, 1200, true, false);
            for (int t = 0; t < 600; t++) {
                level.tickChunk(chunk, 0);
            }

            boolean loadedAnyNeighbor = false;
            for (int d = 0; d < 4; d++) {
                if (!wasLoaded[d] && level.getChunkSource().getChunkNow(cx + dirs[d][0], cz + dirs[d][1]) != null) {
                    loadedAnyNeighbor = true;
                }
            }
            JsonObject out = new JsonObject();
            out.addProperty("loadedAnyNeighbor", loadedAnyNeighbor);
            ctx.recordReturn("ServerLevel.tickChunk", out);
        } finally {
            if (origRaining) {
                level.setWeatherParameters(0, 6000, true, origThundering);
            } else {
                level.setWeatherParameters(6000, 0, false, false);
            }
        }
    }

    private static boolean anyNeighborLoaded(ServerLevel level, int cx, int cz, int[][] dirs) {
        for (int[] dir : dirs) {
            if (level.getChunkSource().getChunkNow(cx + dir[0], cz + dir[1]) != null) {
                return true;
            }
        }
        return false;
    }

    private static void placeEdgeWater(ServerLevel level, LevelChunk chunk, int x, int z) {
        int y = chunk.getHeight(Heightmap.Types.MOTION_BLOCKING, x & 15, z & 15);
        level.setBlock(new BlockPos(x, y, z), Blocks.WATER.defaultBlockState(), 2);
    }
}
