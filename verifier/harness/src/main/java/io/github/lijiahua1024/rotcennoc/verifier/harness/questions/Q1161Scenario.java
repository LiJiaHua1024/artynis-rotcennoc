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
 * Q1161: {@code net/minecraft/world/level/LevelSettings#m_247275_} (withDataConfiguration).
 *
 * <p>Covers {@code patches/net/minecraft/world/level/LevelSettings.java.patch#3.3}:
 * preserves {@code lifecycle} instead of resetting it to {@link Lifecycle#stable()}.
 */
public final class Q1161Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q1161";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        LevelSettings experimental = new LevelSettings(
                "q1161_world", GameType.SURVIVAL, false, Difficulty.NORMAL, false,
                new GameRules(), WorldDataConfiguration.DEFAULT, Lifecycle.experimental());
        LevelSettings updated = experimental.withDataConfiguration(WorldDataConfiguration.DEFAULT);
        Lifecycle result = updated.getLifecycle();

        JsonObject out = new JsonObject();
        out.addProperty("isExperimental", result == Lifecycle.experimental());
        out.addProperty("isStable", result == Lifecycle.stable());
        out.addProperty("levelName", updated.levelName());
        ctx.recordReturn("LevelSettings.withDataConfiguration", out);
    }
}
