package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;
import net.minecraftforge.event.level.ChunkEvent;

/**
 * Q0548: {@code net/minecraft/server/level/ChunkMap#m_140181_} (scheduleUnload).
 *
 * <p>Covers {@code patches/net/minecraft/server/level/ChunkMap.java.patch#2.1}:
 * posting {@code ChunkEvent.Unload} when a {@code LevelChunk} unloads.
 */
public final class Q0548Scenario implements QuestionScenario {
    private static final ChunkPos TARGET_CHUNK = new ChunkPos(6000, 6000);

    @Override
    public String questionId() {
        return "Q0548";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ServerChunkCache chunkSource = level.getChunkSource();
        final boolean[] unloaded = new boolean[]{false};
        final boolean[] active = new boolean[]{false};

        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((ChunkEvent.Unload event) -> {
                if (active[0] && event.getLevel() == level && event.getChunk().getPos().equals(TARGET_CHUNK)) {
                    unloaded[0] = true;
                }
            });

            chunkSource.addRegionTicket(TicketType.FORCED, TARGET_CHUNK, 0, TARGET_CHUNK);
            level.getChunk(TARGET_CHUNK.x, TARGET_CHUNK.z);
            chunkSource.removeRegionTicket(TicketType.FORCED, TARGET_CHUNK, 0, TARGET_CHUNK);

            active[0] = true;
            int ticksRun = 0;
            while (!unloaded[0] && ticksRun < 20) {
                chunkSource.tick(() -> true, false);
                ticksRun++;
            }
            active[0] = false;

            JsonObject out = new JsonObject();
            out.addProperty("chunkX", TARGET_CHUNK.x);
            out.addProperty("chunkZ", TARGET_CHUNK.z);
            out.addProperty("unloadEventFired", unloaded[0]);
            out.addProperty("stillLoaded", chunkSource.getChunkNow(TARGET_CHUNK.x, TARGET_CHUNK.z) != null);
            ctx.recordReturn("ChunkMap.scheduleUnload", out);
        } finally {
            chunkSource.removeRegionTicket(TicketType.FORCED, TARGET_CHUNK, 0, TARGET_CHUNK);
        }
    }
}
