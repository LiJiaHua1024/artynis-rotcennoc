package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameType;
import net.minecraftforge.event.level.ChunkWatchEvent;

/**
 * Q0553: {@code net/minecraft/server/level/ChunkMap#m_183760_} (playerLoadedChunk).
 *
 * <p>Covers {@code patches/net/minecraft/server/level/ChunkMap.java.patch#7.1}:
 * {@code ForgeEventFactory.fireChunkWatch(player, chunk, this.level)}.
 * Triggered indirectly via {@code addNewPlayer} / {@code getChunkSource().move(player)}
 * so no forbidden {@code org.apache.commons} descriptor is referenced.
 */
public final class Q0553Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0553";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        QuestionArena.clearArena(level);
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q0553Player", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);
        ChunkPos originChunk = new ChunkPos(QuestionArena.ORIGIN);
        final boolean[] watchedAny = new boolean[]{false};
        final boolean[] watchedOrigin = new boolean[]{false};
        final boolean[] levelMatches = new boolean[]{false};

        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((ChunkWatchEvent.Watch e) -> {
                if (e.getPlayer() == player) {
                    watchedAny[0] = true;
                    if (originChunk.equals(e.getPos())) {
                        watchedOrigin[0] = true;
                        levelMatches[0] = e.getLevel() == level;
                    }
                }
            });

            level.addNewPlayer(player);
            level.getChunkSource().move(player);

            JsonObject out = new JsonObject();
            out.addProperty("watchedAny", watchedAny[0]);
            out.addProperty("watchedOrigin", watchedOrigin[0]);
            out.addProperty("levelMatches", levelMatches[0]);
            ctx.recordReturn("ChunkMap.playerLoadedChunk", out);
        } finally {
            level.removePlayerImmediately(player, Entity.RemovalReason.DISCARDED);
            QuestionArena.clearArena(level);
        }
    }
}
