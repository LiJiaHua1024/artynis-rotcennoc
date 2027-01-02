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
 * Q1377: {@code net/minecraft/world/level/storage/PlayerDataStorage#save(Player)}.
 *
 * <p>Covers {@code PlayerDataStorage.java.patch#1.1}:
 * {@code ForgeEventFactory.firePlayerSavingEvent(player, playerDir, player.getStringUUID())}.
 * Triggered via {@code server.getPlayerList().remove(player)} (which calls {@code save(player)}
 * without touching {@code java.io.File} or the unmodifiable player list view).
 */
public final class Q1377Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q1377";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q1377Player", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);
        final int[] eventCount = new int[]{0};

        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((PlayerEvent.SaveToFile event) -> {
                if (event.getEntity() != player) {
                    return;
                }
                eventCount[0]++;
                JsonObject ev = new JsonObject();
                ev.addProperty("playerUuid", event.getPlayerUUID());
                ev.addProperty("matchesUuid", player.getStringUUID().equals(event.getPlayerUUID()));
                ctx.recordEvent("PlayerEvent.SaveToFile", ev);
            });

            server.getPlayerList().remove(player);
        }

        JsonObject out = new JsonObject();
        out.addProperty("eventsFired", eventCount[0]);
        ctx.recordReturn("PlayerDataStorage.save", out);
    }
}
