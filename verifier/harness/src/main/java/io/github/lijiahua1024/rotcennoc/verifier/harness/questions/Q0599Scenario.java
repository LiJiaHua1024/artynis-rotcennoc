package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.Ticket;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;

/**
 * Q0599: {@code net/minecraft/server/level/Ticket#hashCode}.
 *
 * <p>Covers {@code Ticket.java.patch#2.2}: including {@code forceTicks} in {@code hashCode()}.
 */
public final class Q0599Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0599";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ChunkPos pos = new ChunkPos(10, 20);
        Ticket<ChunkPos> falseA = new Ticket<>(TicketType.FORCED, 31, pos, false);
        Ticket<ChunkPos> falseB = new Ticket<>(TicketType.FORCED, 31, pos, false);
        Ticket<ChunkPos> trueA = new Ticket<>(TicketType.FORCED, 31, pos, true);

        // Compare relative hashes instead of raw values because TicketType uses identity hashCode.
        JsonObject out = new JsonObject();
        out.addProperty("sameForceTicksEqual", falseA.hashCode() == falseB.hashCode());
        out.addProperty("diffForceTicksEqual", falseA.hashCode() == trueA.hashCode());
        out.addProperty("hashDiff", trueA.hashCode() - falseA.hashCode());
        ctx.recordReturn("Ticket.hashCode", out);
    }
}
