package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;

/**
 * Q0557: {@code net/minecraft/server/level/ServerChunkCache#m_8387_} (addRegionTicket).
 *
 * <p>Covers {@code patches/net/minecraft/server/level/ServerChunkCache.java.patch#3.1}:
 * delegating 4-arg {@code addRegionTicket} to 5-arg {@code addRegionTicket(..., false)}.
 */
public final class Q0557Scenario implements QuestionScenario {
    private static final ChunkPos TARGET_CHUNK = new ChunkPos(130, 130);

    @Override
    public String questionId() {
        return "Q0557";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ServerChunkCache cache = level.getChunkSource();
        try {
            cache.addRegionTicket(TicketType.FORCED, TARGET_CHUNK, 0, TARGET_CHUNK);
            JsonObject out = new JsonObject();
            out.addProperty("chunkX", TARGET_CHUNK.x);
            out.addProperty("chunkZ", TARGET_CHUNK.z);
            out.addProperty("ticketAdded", true);
            ctx.recordReturn("ServerChunkCache.addRegionTicket", out);
        } finally {
            cache.removeRegionTicket(TicketType.FORCED, TARGET_CHUNK, 0, TARGET_CHUNK);
        }
    }
}
