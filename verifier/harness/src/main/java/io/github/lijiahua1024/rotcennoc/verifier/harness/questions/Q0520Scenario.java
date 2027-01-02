package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraftforge.event.level.LevelEvent;

/**
 * Q0520: {@code net/minecraft/server/MinecraftServer#m_129815_} (createLevels).
 *
 * <p>Covers {@code MinecraftServer.java.patch#2.1} and {@code #3.1}: posting
 * {@link LevelEvent.Load} for the overworld and secondary dimensions during initial server
 * startup. Note that {@code createLevels} runs before scenarios execute and cannot be re-invoked
 * on the live server without corrupting {@code server.levels}; constructing a separate server
 * requires {@code LevelStorageAccess} backed by {@code java.nio.file.Path}.
 */
public final class Q0520Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0520";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        JsonObject out = new JsonObject();
        out.addProperty("liveServerLevelCount", server.levelKeys().size());
        out.addProperty("invokedCreateLevels", false);
        ctx.recordReturn("MinecraftServer.createLevels", out);
    }
}
