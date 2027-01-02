package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;
import net.minecraftforge.event.entity.player.PlayerWakeUpEvent;

/**
 * Q0924: {@code net/minecraft/world/entity/player/Player#m_6145_} (stopSleepInBed).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/player/Player.java.patch#29.1}:
 * fires {@link PlayerWakeUpEvent} via {@code ForgeEventFactory.onPlayerWakeup}.
 */
public final class Q0924Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0924";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q0924Player", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);

        final String[] currentCase = new String[]{""};
        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((PlayerWakeUpEvent event) -> {
                if (event.getEntity() != player) {
                    return;
                }
                JsonObject data = new JsonObject();
                data.addProperty("case", currentCase[0]);
                data.addProperty("wakeImmediately", event.wakeImmediately());
                data.addProperty("updateLevel", event.updateLevel());
                ctx.recordEvent("PlayerWakeUpEvent", data);
            });

            currentCase[0] = "wake_false_true";
            player.stopSleepInBed(false, true);
            recordMarker(ctx, currentCase[0]);

            currentCase[0] = "wake_true_false";
            player.stopSleepInBed(true, false);
            recordMarker(ctx, currentCase[0]);
        }
    }

    private static void recordMarker(ScenarioContext ctx, String caseName) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("done", true);
        ctx.recordReturn("Player.stopSleepInBed", out);
    }
}
