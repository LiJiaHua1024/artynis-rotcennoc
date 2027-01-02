package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;

/**
 * Q0478: {@code net/minecraft/network/chat/contents/TranslatableContents#m_237515_} (decomposeTemplate).
 *
 * <p>Covers {@code patches/net/minecraft/network/chat/contents/TranslatableContents.java.patch#1.1}:
 * delegating to {@code TextComponentMessageFormatHandler.handle(...)} when {@code j == 0}.
 */
public final class Q0478Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0478";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        // Case 1 (j == 0, MessageFormat placeholders): Forge formats {0}/{1}, vanilla leaves literal braces.
        record(ctx, "message_format",
                Component.translatableWithFallback("q0478.message_format", "{0} has {1} gems", "Alex", 5));

        // Case 2 (j > 0, printf-style %s): skips TextComponentMessageFormatHandler.
        record(ctx, "printf_format",
                Component.translatableWithFallback("q0478.printf_format", "%s has %s gems", "Alex", 5));

        // Case 3 (j == 0, plain fallback with no placeholders).
        record(ctx, "plain_text",
                Component.translatableWithFallback("q0478.plain", "no placeholders"));
    }

    private static void record(ScenarioContext ctx, String caseName, Component component) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("rendered", component.getString());
        ctx.recordReturn("TranslatableContents.decomposeTemplate", out);
    }
}
