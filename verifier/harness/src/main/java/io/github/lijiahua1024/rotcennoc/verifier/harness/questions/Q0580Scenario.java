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
 * Q0580: {@code net/minecraft/server/level/ServerPlayer#m_143403_} (setGameMode).
 *
 * <p>Covers {@code patches/net/minecraft/server/level/ServerPlayer.java.patch#13.1}:
 * {@code gameMode = ForgeHooks.onChangeGameMode(this, this.gameMode.getGameModeForPlayer(), gameMode); if (gameMode == null) return false;}.
 */
public final class Q0580Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0580";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q0580Player", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);
        final String[] currentCase = new String[]{""};
        final boolean[] cancelEvent = new boolean[]{false};
        final GameType[] overrideMode = new GameType[]{null};
        final boolean[] eventFired = new boolean[]{false};

        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((PlayerEvent.PlayerChangeGameModeEvent event) -> {
                if (event.getEntity() != player) {
                    return;
                }
                eventFired[0] = true;
                if (cancelEvent[0]) {
                    event.setCanceled(true);
                } else if (overrideMode[0] != null) {
                    event.setNewGameMode(overrideMode[0]);
                }
                JsonObject ev = new JsonObject();
                ev.addProperty("case", currentCase[0]);
                ev.addProperty("currentMode", event.getCurrentGameMode().name());
                ev.addProperty("newMode", event.getNewGameMode().name());
                ev.addProperty("canceled", event.isCanceled());
                ctx.recordEvent("PlayerChangeGameModeEvent", ev);
            });

            runCase(player, "canceled", GameType.SURVIVAL, GameType.CREATIVE, true, null,
                    currentCase, cancelEvent, overrideMode, eventFired, ctx);
            runCase(player, "modified_to_adventure", GameType.SURVIVAL, GameType.CREATIVE, false, GameType.ADVENTURE,
                    currentCase, cancelEvent, overrideMode, eventFired, ctx);
            runCase(player, "allowed", GameType.SURVIVAL, GameType.CREATIVE, false, null,
                    currentCase, cancelEvent, overrideMode, eventFired, ctx);
            runCase(player, "same_mode", GameType.CREATIVE, GameType.CREATIVE, false, null,
                    currentCase, cancelEvent, overrideMode, eventFired, ctx);
        } finally {
            player.gameMode.changeGameModeForPlayer(GameType.SURVIVAL);
        }
    }

    private static void runCase(ServerPlayer player, String caseName, GameType start, GameType target,
                                boolean cancel, GameType override, String[] currentCase, boolean[] cancelEvent,
                                GameType[] overrideMode, boolean[] eventFired, ScenarioContext ctx) {
        currentCase[0] = caseName;
        cancelEvent[0] = cancel;
        overrideMode[0] = override;
        eventFired[0] = false;

        player.gameMode.changeGameModeForPlayer(start);
        boolean changed = player.setGameMode(target);
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("eventFired", eventFired[0]);
        out.addProperty("changed", changed);
        out.addProperty("modeAfter", player.gameMode.getGameModeForPlayer().name());
        ctx.recordReturn("ServerPlayer.setGameMode", out);
    }
}
