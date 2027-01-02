package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import com.mojang.serialization.Lifecycle;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;

/**
 * Q1163: {@code net/minecraft/world/level/LevelSettings#m_46922_} (withGameType).
 *
 * <p>Covers {@code patches/net/minecraft/world/level/LevelSettings.java.patch#3.1}:
 * preserving {@code this.lifecycle} instead of dropping it to {@code Lifecycle.stable()}.
 */
public final class Q1163Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q1163";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        LevelSettings experimental = new LevelSettings(
                "q1163", GameType.SURVIVAL, false, Difficulty.NORMAL, false,
                new GameRules(), WorldDataConfiguration.DEFAULT, Lifecycle.experimental());
        LevelSettings updated = experimental.withGameType(GameType.CREATIVE);

        JsonObject out = new JsonObject();
        out.addProperty("beforeExperimental", experimental.getLifecycle().equals(Lifecycle.experimental()));
        out.addProperty("afterExperimental", updated.getLifecycle().equals(Lifecycle.experimental()));
        out.addProperty("afterStable", updated.getLifecycle().equals(Lifecycle.stable()));
        out.addProperty("gameType", updated.gameType().name());
        ctx.recordReturn("LevelSettings.withGameType", out);
    }
}
