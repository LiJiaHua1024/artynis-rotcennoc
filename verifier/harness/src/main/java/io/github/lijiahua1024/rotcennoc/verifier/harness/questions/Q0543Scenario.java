package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;

/**
 * Q0543: {@code net/minecraft/server/dedicated/ServerWatchdog#run}.
 *
 * <p>Covers {@code ServerWatchdog.java.patch#1.1}: changing the watchdog crash report error
 * message string. {@code ServerWatchdog#run()} runs an infinite loop that terminates the JVM via
 * {@code halt(1)} when a tick exceeds max time, so it cannot be executed safely in-process.
 */
public final class Q0543Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0543";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        JsonObject out = new JsonObject();
        out.addProperty("invokedWatchdogRun", false);
        ctx.recordReturn("ServerWatchdog.run", out);
    }
}
