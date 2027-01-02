package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.CrashReport;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;

/**
 * Q0012: {@code net/minecraft/CrashReport#getExceptionMessage}.
 *
 * <p>Covers {@code CrashReport.java.patch#3.1}: delegating to
 * {@code CrashReportExtender.generateEnhancedStackTrace(throwable)}.
 */
public final class Q0012Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0012";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        CrashReport report = new CrashReport("q0012_title", new IllegalStateException("q0012_cause"));
        String msg = report.getExceptionMessage();
        JsonObject out = new JsonObject();
        out.addProperty("nonEmpty", msg != null && !msg.isEmpty());
        out.addProperty("hasEnhancedMarker", msg != null && msg.contains("[") && msg.contains("]"));
        ctx.recordReturn("CrashReport.getExceptionMessage", out);
    }
}
