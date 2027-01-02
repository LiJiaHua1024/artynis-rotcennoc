package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.rcon.RconConsoleSource;

/**
 * Q0644: {@code net/minecraft/server/rcon/RconConsoleSource#sendSystemMessage(Component)}.
 *
 * <p>Covers {@code RconConsoleSource.java.patch#1.1}: appending {@code "\n"} after each message
 * (MC-7569).
 */
public final class Q0644Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0644";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        RconConsoleSource rcon = new RconConsoleSource(server);

        rcon.prepareForCommand();
        rcon.sendSystemMessage(Component.literal("alpha"));
        rcon.sendSystemMessage(Component.literal("beta"));
        String multi = rcon.getCommandResponse();

        rcon.prepareForCommand();
        rcon.sendSystemMessage(Component.literal("single"));
        String single = rcon.getCommandResponse();

        JsonObject out = new JsonObject();
        out.addProperty("multi", multi);
        out.addProperty("single", single);
        ctx.recordReturn("RconConsoleSource.sendSystemMessage", out);
    }
}
