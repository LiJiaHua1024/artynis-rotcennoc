package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.storage.ServerLevelData;

/**
 * Q0559: {@code net/minecraft/server/level/ServerChunkCache#m_8490_} (tickChunks).
 *
 * <p>Covers {@code patches/net/minecraft/server/level/ServerChunkCache.java.patch#2.1}:
 * allowing chunks with {@code distanceManager.shouldForceTicks(chunkLong)} to tick without nearby players.
 */
public final class Q0559Scenario implements QuestionScenario {
    private static final ChunkPos TARGET_CHUNK = new ChunkPos(6200, 6200);

    @Override
    public String questionId() {
        return "Q0559";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ServerChunkCache chunkSource = level.getChunkSource();
        ServerLevelData levelData = (ServerLevelData) level.getLevelData();
        long prevGameTime = level.getGameTime();
        try {
            chunkSource.addRegionTicket(TicketType.FORCED, TARGET_CHUNK, 0, TARGET_CHUNK, true);
            LevelChunk chunk = level.getChunk(TARGET_CHUNK.x, TARGET_CHUNK.z);
            chunk.setInhabitedTime(0L);
            long before = chunk.getInhabitedTime();
            levelData.setGameTime(prevGameTime + 10L);
            chunkSource.tick(() -> true, true);
            long after = chunk.getInhabitedTime();

            JsonObject out = new JsonObject();
            out.addProperty("chunkX", TARGET_CHUNK.x);
            out.addProperty("chunkZ", TARGET_CHUNK.z);
            out.addProperty("inhabitedTimeIncreased", after > before);
            ctx.recordReturn("ServerChunkCache.tickChunks", out);
        } finally {
            levelData.setGameTime(prevGameTime);
            chunkSource.removeRegionTicket(TicketType.FORCED, TARGET_CHUNK, 0, TARGET_CHUNK, true);
        }
    }
}
