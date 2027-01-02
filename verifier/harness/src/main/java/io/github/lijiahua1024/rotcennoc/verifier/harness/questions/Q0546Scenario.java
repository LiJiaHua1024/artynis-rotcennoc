package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ChunkHolder;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;

import java.util.List;

/**
 * Q0546: {@code net/minecraft/server/level/ChunkHolder#<init>}.
 *
 * <p>Covers {@code ChunkHolder.java.patch#1.1}: package-private field {@code LevelChunk currentlyLoading;}.
 */
public final class Q0546Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0546";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ChunkHolder holder = new ChunkHolder(
                new ChunkPos(125, 125),
                33,
                level,
                level.getLightEngine(),
                (pos, levelSupplier, ticketLevel, consumer) -> {
                },
                (pos, boundaryOnly) -> List.of()
        );

        JsonObject out = new JsonObject();
        out.addProperty("ticketLevel", holder.getTicketLevel());
        out.addProperty("chunkX", holder.getPos().x);
        out.addProperty("chunkZ", holder.getPos().z);
        ctx.recordReturn("ChunkHolder.init", out);
    }
}
