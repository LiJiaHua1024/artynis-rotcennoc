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
 * Q0600: {@code net/minecraft/server/level/Ticket#toString()Ljava/lang/String;}.
 *
 * <p>Covers {@code patches/net/minecraft/server/level/Ticket.java.patch#2.3}:
 * appending {@code " force ticks " + forceTicks} to {@code Ticket#toString()}.
 */
public final class Q0600Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0600";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ChunkPos pos = new ChunkPos(10, 20);
        recordTicket(ctx, "force_ticks_false", new Ticket<>(TicketType.FORCED, 31, pos, false));
        recordTicket(ctx, "force_ticks_true", new Ticket<>(TicketType.FORCED, 31, pos, true));
    }

    private static void recordTicket(ScenarioContext ctx, String caseName, Ticket<ChunkPos> ticket) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("forceTicks", ticket.isForceTicks());
        out.addProperty("text", ticket.toString());
        ctx.recordReturn("Ticket.toString", out);
    }
}
