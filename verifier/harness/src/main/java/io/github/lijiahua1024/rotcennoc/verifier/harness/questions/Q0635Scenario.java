package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.PlayerList;
import net.minecraft.world.level.GameType;
import net.minecraftforge.event.entity.player.PlayerEvent;

/**
 * Q0635: {@code net/minecraft/server/players/PlayerList#m_11236_} (respawn).
 *
 * <p>Covers {@code patches/net/minecraft/server/players/PlayerList.java.patch#8.1}:
 * posting {@code PlayerEvent.PlayerRespawnEvent} via {@code ForgeEventFactory.firePlayerRespawnEvent}.
 */
public final class Q0635Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0635";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        PlayerList playerList = server.getPlayerList();
        ServerPlayer first = QuestionArena.createFakePlayer(
                server, level, "Q0635Player", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);
        ServerPlayer second = null;
        ServerPlayer third = null;

        final String[] currentCase = new String[]{""};
        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((PlayerEvent.PlayerRespawnEvent event) -> {
                if (currentCase[0].isEmpty()) {
                    return;
                }
                JsonObject ev = new JsonObject();
                ev.addProperty("case", currentCase[0]);
                ev.addProperty("isEndConquered", event.isEndConquered());
                ev.addProperty("playerName", event.getEntity().getGameProfile().getName());
                ctx.recordEvent("PlayerRespawnEvent", ev);
            });

            currentCase[0] = "respawn_normal";
            second = playerList.respawn(first, false);
            currentCase[0] = "";
            recordRespawn(ctx, "respawn_normal", second);

            currentCase[0] = "respawn_end_conquered";
            third = playerList.respawn(second, true);
            currentCase[0] = "";
            recordRespawn(ctx, "respawn_end_conquered", third);
        } finally {
            if (third != null) {
                playerList.remove(third);
            } else if (second != null) {
                playerList.remove(second);
            }
            first.discard();
            if (second != null) {
                second.discard();
            }
            if (third != null) {
                third.discard();
            }
        }
    }

    private static void recordRespawn(ScenarioContext ctx, String caseName, ServerPlayer player) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("hasPlayer", player != null);
        out.addProperty("playerName", player == null ? "null" : player.getGameProfile().getName());
        ctx.recordReturn("PlayerList.respawn", out);
    }
}
