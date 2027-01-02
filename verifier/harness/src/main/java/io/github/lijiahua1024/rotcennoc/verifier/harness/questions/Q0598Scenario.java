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
 * Q0598: {@code net/minecraft/server/level/Ticket#equals}.
 *
 * <p>Covers {@code patches/net/minecraft/server/level/Ticket.java.patch#2.1}:
 * includes {@code this.forceTicks == ticket.forceTicks} in equality comparison.
 */
public final class Q0598Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0598";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ChunkPos posA = new ChunkPos(10, 20);
        ChunkPos posB = new ChunkPos(11, 20);
        Ticket<ChunkPos> forcedTrueA = new Ticket<>(TicketType.FORCED, 31, posA, true);
        Ticket<ChunkPos> forcedFalseA = new Ticket<>(TicketType.FORCED, 31, posA, false);
        Ticket<ChunkPos> forcedTrueACopy = new Ticket<>(TicketType.FORCED, 31, posA, true);
        Ticket<ChunkPos> forcedFalseACopy = new Ticket<>(TicketType.FORCED, 31, posA, false);
        Ticket<ChunkPos> diffLevel = new Ticket<>(TicketType.FORCED, 32, posA, true);
        Ticket<ChunkPos> diffType = new Ticket<>(TicketType.UNKNOWN, 31, posA, true);
        Ticket<ChunkPos> diffKey = new Ticket<>(TicketType.FORCED, 31, posB, true);

        record(ctx, "same_self", forcedTrueA.equals(forcedTrueA));
        record(ctx, "null", forcedTrueA.equals(null));
        record(ctx, "other_type", forcedTrueA.equals("not_a_ticket"));
        record(ctx, "diff_force_ticks_true_false", forcedTrueA.equals(forcedFalseA));
        record(ctx, "diff_force_ticks_false_true", forcedFalseA.equals(forcedTrueA));
        record(ctx, "same_force_ticks_true", forcedTrueA.equals(forcedTrueACopy));
        record(ctx, "same_force_ticks_false", forcedFalseA.equals(forcedFalseACopy));
        record(ctx, "diff_level", forcedTrueA.equals(diffLevel));
        record(ctx, "diff_type", forcedTrueA.equals(diffType));
        record(ctx, "diff_key", forcedTrueA.equals(diffKey));
    }

    private static void record(ScenarioContext ctx, String caseName, boolean result) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("equals", result);
        ctx.recordReturn("Ticket.equals", out);
    }
}
