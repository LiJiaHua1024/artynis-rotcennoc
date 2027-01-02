package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraftforge.event.OnDatapackSyncEvent;

/**
 * Q0640: {@code net/minecraft/server/players/PlayerList#m_11315_} (reloadResources).
 *
 * <p>Covers {@code PlayerList.java.patch#14.1}: posting
 * {@code new OnDatapackSyncEvent(this, null)}.
 */
public final class Q0640Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0640";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        final int[] count = new int[]{0};
        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((OnDatapackSyncEvent event) -> {
                count[0]++;
                JsonObject ev = new JsonObject();
                ev.addProperty("playerIsNull", event.getPlayer() == null);
                ev.addProperty("samePlayerList", event.getPlayerList() == server.getPlayerList());
                ctx.recordEvent("OnDatapackSyncEvent", ev);
            });

            server.getPlayerList().reloadResources();
        }
        JsonObject out = new JsonObject();
        out.addProperty("eventCount", count[0]);
        ctx.recordReturn("PlayerList.reloadResources", out);
    }
}
