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

import java.util.Set;
import java.util.TreeSet;

/**
 * Q0552: {@code net/minecraft/server/level/ChunkMap#updateChunkTracking}.
 *
 * <p>Covers {@code ChunkMap.java.patch#5.1}:
 * {@code ForgeEventFactory.fireChunkUnWatch(player, pos, level)} when {@code !load && wasLoaded}.
 * Triggered through {@link ServerLevel#addNewPlayer(ServerPlayer)} and
 * {@link ServerLevel#removePlayerImmediately(ServerPlayer, Entity.RemovalReason)} so the scenario
 * never references forbidden {@code org.apache.commons.lang3.mutable.MutableObject}.
 */
public final class Q0552Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0552";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q0552Player", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);
        ChunkPos originChunk = new ChunkPos(QuestionArena.ORIGIN);
        String originKey = originChunk.x + "," + originChunk.z;
        Set<String> unwatched = new TreeSet<>();

        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((ChunkWatchEvent.UnWatch event) -> {
                if (event.getPlayer() != player || event.getLevel() != level) {
                    return;
                }
                ChunkPos pos = event.getPos();
                unwatched.add(pos.x + "," + pos.z);
            });

            level.addNewPlayer(player);
            level.removePlayerImmediately(player, Entity.RemovalReason.DISCARDED);
        } finally {
            if (!player.isRemoved()) {
                level.removePlayerImmediately(player, Entity.RemovalReason.DISCARDED);
            }
        }

        JsonObject out = new JsonObject();
        out.addProperty("unwatchCount", unwatched.size());
        out.addProperty("hasUnwatch", !unwatched.isEmpty());
        out.addProperty("originUnwatched", unwatched.contains(originKey));
        out.addProperty("viewDistance", server.getPlayerList().getViewDistance());
        ctx.recordReturn("ChunkMap.updateChunkTracking", out);
    }
}
