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
 * Q1165: {@code net/minecraft/world/level/LevelSettings#m_46935_} (copy).
 *
 * <p>Covers {@code patches/net/minecraft/world/level/LevelSettings.java.patch#3.4}:
 * preserving {@code this.lifecycle} in {@code copy()}.
 */
public final class Q1165Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q1165";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        recordCopy(ctx, "experimental", Lifecycle.experimental());
        recordCopy(ctx, "stable", Lifecycle.stable());
        recordCopy(ctx, "deprecated", Lifecycle.deprecated(3));
    }

    private static void recordCopy(ScenarioContext ctx, String caseName, Lifecycle lifecycle) {
        LevelSettings orig = new LevelSettings(
                "q1165_world", GameType.SURVIVAL, false, Difficulty.NORMAL, false,
                new GameRules(), WorldDataConfiguration.DEFAULT, lifecycle);
        LevelSettings copied = orig.copy();

        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("levelName", copied.levelName());
        out.addProperty("lifecycleMatches", lifecycle.equals(copied.getLifecycle()));
        out.addProperty("lifecycle", copied.getLifecycle().toString());
        ctx.recordReturn("LevelSettings.copy", out);
    }
}
