package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import com.mojang.serialization.Lifecycle;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraftforge.event.DifficultyChangeEvent;

/**
 * Q1162: {@code net/minecraft/world/level/LevelSettings#m_46918_} (withDifficulty).
 *
 * <p>Covers {@code patches/net/minecraft/world/level/LevelSettings.java.patch#3.2}:
 * firing {@link DifficultyChangeEvent} via {@code ForgeHooks.onDifficultyChange} and preserving lifecycle.
 */
public final class Q1162Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q1162";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        final boolean[] eventFired = new boolean[]{false};
        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((DifficultyChangeEvent event) -> {
                eventFired[0] = true;
                JsonObject ev = new JsonObject();
                ev.addProperty("oldDifficulty", event.getOldDifficulty().name());
                ev.addProperty("newDifficulty", event.getDifficulty().name());
                ctx.recordEvent("DifficultyChangeEvent", ev);
            });

            LevelSettings orig = new LevelSettings(
                    "q1162_world", GameType.SURVIVAL, false, Difficulty.EASY, false,
                    new GameRules(), WorldDataConfiguration.DEFAULT, Lifecycle.experimental());
            LevelSettings updated = orig.withDifficulty(Difficulty.HARD);

            JsonObject out = new JsonObject();
            out.addProperty("eventFired", eventFired[0]);
            out.addProperty("difficulty", updated.difficulty().name());
            out.addProperty("lifecycle", updated.getLifecycle().toString());
            ctx.recordReturn("LevelSettings.withDifficulty", out);
        }
    }
}
