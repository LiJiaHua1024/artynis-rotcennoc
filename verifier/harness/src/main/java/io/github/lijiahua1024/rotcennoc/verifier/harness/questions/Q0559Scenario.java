package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameType;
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
    private static final ChunkPos PLAYER_CHUNK = new ChunkPos(6210, 6210);

    @Override
    public String questionId() {
        return "Q0559";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ServerChunkCache chunkSource = level.getChunkSource();
        ServerLevelData levelData = (ServerLevelData) level.getLevelData();
        long prevGameTime = level.getGameTime();
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q0559Player",
                PLAYER_CHUNK.getMiddleBlockPosition(100), GameType.SURVIVAL, ctx, true);
        try {
            level.addNewPlayer(player);
            chunkSource.addRegionTicket(TicketType.FORCED, TARGET_CHUNK, 2, TARGET_CHUNK, true);
            chunkSource.addRegionTicket(TicketType.FORCED, PLAYER_CHUNK, 2, PLAYER_CHUNK, false);
            chunkSource.runDistanceManagerUpdates();

            LevelChunk forcedChunk = level.getChunk(TARGET_CHUNK.x, TARGET_CHUNK.z);
            LevelChunk playerChunk = level.getChunk(PLAYER_CHUNK.x, PLAYER_CHUNK.z);
            forcedChunk.setInhabitedTime(0L);
            playerChunk.setInhabitedTime(0L);
            levelData.setGameTime(prevGameTime + 10L);
            chunkSource.tick(() -> true, true);

            JsonObject out = new JsonObject();
            out.addProperty("forcedInhabitedIncreased", forcedChunk.getInhabitedTime() > 0L);
            out.addProperty("playerInhabitedIncreased", playerChunk.getInhabitedTime() > 0L);
            ctx.recordReturn("ServerChunkCache.tickChunks", out);
        } finally {
            levelData.setGameTime(prevGameTime);
            level.removePlayerImmediately(player, Entity.RemovalReason.DISCARDED);
            player.discard();
            chunkSource.removeRegionTicket(TicketType.FORCED, TARGET_CHUNK, 2, TARGET_CHUNK, true);
            chunkSource.removeRegionTicket(TicketType.FORCED, PLAYER_CHUNK, 2, PLAYER_CHUNK, false);
            chunkSource.runDistanceManagerUpdates();
        }
    }
}
