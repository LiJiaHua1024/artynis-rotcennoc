package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraftforge.event.level.LevelEvent;

/**
 * Q0570: {@code net/minecraft/server/level/ServerLevel#m_8643_} (save).
 *
 * <p>Covers {@code patches/net/minecraft/server/level/ServerLevel.java.patch#10.1}:
 * posting {@code LevelEvent.Save} when {@code skipSave} is {@code false}.
 */
public final class Q0570Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0570";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        final int[] saveEventCount = new int[]{0};
        final String[] currentCase = new String[]{""};
        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((LevelEvent.Save event) -> {
                if (event.getLevel() == level && !currentCase[0].isEmpty()) {
                    saveEventCount[0]++;
                    JsonObject ev = new JsonObject();
                    ev.addProperty("case", currentCase[0]);
                    ctx.recordEvent("LevelEvent.Save", ev);
                }
            });

            currentCase[0] = "save_normal";
            level.save(null, false, false);
            currentCase[0] = "";

            currentCase[0] = "save_skipped";
            level.save(null, false, true);
            currentCase[0] = "";

            JsonObject out = new JsonObject();
            out.addProperty("saveEventCount", saveEventCount[0]);
            ctx.recordReturn("ServerLevel.save", out);
        }
    }
}
