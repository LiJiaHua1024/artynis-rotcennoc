package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;

/**
 * Q0513: {@code net/minecraft/server/Bootstrap#m_135870_} (bootStrap).
 *
 * <p>Covers {@code patches/net/minecraft/server/Bootstrap.java.patch#1.1}:
 * runs {@code GameData.vanillaSnapshot()}, {@code NetworkHooks.init()}, and skips {@code wrapStreams()}.
 */
public final class Q0513Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0513";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Bootstrap.bootStrap();
        JsonObject out = new JsonObject();
        out.addProperty("bootstrapped", true);
        ctx.recordReturn("Bootstrap.bootStrap", out);
    }
}
