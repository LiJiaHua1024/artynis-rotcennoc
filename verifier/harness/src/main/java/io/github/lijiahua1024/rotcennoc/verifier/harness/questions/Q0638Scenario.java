package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;
import net.minecraftforge.event.entity.player.PlayerEvent;

/**
 * Q0638: {@code net/minecraft/server/players/PlayerList#m_11286_} (remove).
 *
 * <p>Covers {@code patches/net/minecraft/server/players/PlayerList.java.patch#7.1}:
 * posting {@code PlayerEvent.PlayerLoggedOutEvent} via {@code ForgeEventFactory.firePlayerLoggedOut}.
 */
public final class Q0638Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0638";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q0638Player", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);
        final boolean[] eventFired = new boolean[]{false};
        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((PlayerEvent.PlayerLoggedOutEvent event) -> {
                if (event.getEntity() == player) {
                    eventFired[0] = true;
                    JsonObject ev = new JsonObject();
                    ev.addProperty("playerName", event.getEntity().getGameProfile().getName());
                    ctx.recordEvent("PlayerLoggedOutEvent", ev);
                }
            });

            server.getPlayerList().remove(player);

            JsonObject out = new JsonObject();
            out.addProperty("eventFired", eventFired[0]);
            ctx.recordReturn("PlayerList.remove", out);
        } finally {
            player.discard();
        }
    }
}
