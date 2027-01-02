package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraftforge.event.level.ChunkTicketLevelUpdatedEvent;

/**
 * Q0547: {@code net/minecraft/server/level/ChunkMap#m_140176_} (updateChunkScheduling).
 *
 * <p>Covers {@code patches/net/minecraft/server/level/ChunkMap.java.patch#1.1}:
 * fires {@link ChunkTicketLevelUpdatedEvent} when a chunk ticket level changes.
 */
public final class Q0547Scenario implements QuestionScenario {
    private static final int TARGET_CHUNK_X = 140;
    private static final int TARGET_CHUNK_Z = 140;

    @Override
    public String questionId() {
        return "Q0547";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        long targetPosLong = ChunkPos.asLong(TARGET_CHUNK_X, TARGET_CHUNK_Z);

        // Ensure clean unforced starting state.
        level.setChunkForced(TARGET_CHUNK_X, TARGET_CHUNK_Z, false);
        level.getChunkSource().tick(() -> true, false);

        final String[] currentCase = new String[]{""};
        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((ChunkTicketLevelUpdatedEvent event) -> {
                if (event.getLevel() != level || event.getChunkPos() != targetPosLong) {
                    return;
                }
                JsonObject data = new JsonObject();
                data.addProperty("case", currentCase[0]);
                data.addProperty("chunkX", ChunkPos.getX(event.getChunkPos()));
                data.addProperty("chunkZ", ChunkPos.getZ(event.getChunkPos()));
                data.addProperty("oldLevel", event.getOldTicketLevel());
                data.addProperty("newLevel", event.getNewTicketLevel());
                data.addProperty("hasHolder", event.getChunkHolder() != null);
                ctx.recordEvent("ChunkTicketLevelUpdatedEvent", data);
            });

            // Case 1: force chunk -> ticket level drops into loaded range and fires event.
            currentCase[0] = "force_chunk";
            boolean forced = level.setChunkForced(TARGET_CHUNK_X, TARGET_CHUNK_Z, true);
            level.getChunkSource().tick(() -> true, false);
            recordStep(ctx, currentCase[0], forced);

            // Case 2: unforce chunk -> ticket level rises back out of loaded range and fires event.
            currentCase[0] = "unforce_chunk";
            boolean unforced = level.setChunkForced(TARGET_CHUNK_X, TARGET_CHUNK_Z, false);
            level.getChunkSource().tick(() -> true, false);
            recordStep(ctx, currentCase[0], unforced);
        } finally {
            level.setChunkForced(TARGET_CHUNK_X, TARGET_CHUNK_Z, false);
            level.getChunkSource().tick(() -> true, false);
        }
    }

    private static void recordStep(ScenarioContext ctx, String caseName, boolean changed) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("changed", changed);
        ctx.recordReturn("ChunkMap.updateChunkScheduling", out);
    }
}
