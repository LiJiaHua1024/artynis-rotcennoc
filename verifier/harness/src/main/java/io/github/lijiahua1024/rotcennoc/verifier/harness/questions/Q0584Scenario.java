package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.stats.Stats;
import net.minecraft.world.level.GameType;
import net.minecraftforge.event.entity.living.LivingDeathEvent;

/**
 * Q0584: {@code net/minecraft/server/level/ServerPlayer#m_6667_} (die).
 *
 * <p>Covers {@code patches/net/minecraft/server/level/ServerPlayer.java.patch#1.1}:
 * {@code if (ForgeHooks.onLivingDeath(this, source)) return;}.
 */
public final class Q0584Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0584";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ServerPlayer cancelPlayer = QuestionArena.createFakePlayer(
                server, level, "Q0584CancelPlayer", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);
        ServerPlayer allowPlayer = QuestionArena.createFakePlayer(
                server, level, "Q0584AllowPlayer", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);

        cancelPlayer.getStats().setValue(cancelPlayer, Stats.CUSTOM.get(Stats.DEATHS), 0);
        allowPlayer.getStats().setValue(allowPlayer, Stats.CUSTOM.get(Stats.DEATHS), 0);

        final String[] currentCase = new String[]{""};
        final boolean[] cancelNext = new boolean[]{false};
        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((LivingDeathEvent event) -> {
                if ((event.getEntity() != cancelPlayer && event.getEntity() != allowPlayer) || currentCase[0].isEmpty()) {
                    return;
                }
                if (cancelNext[0]) {
                    event.setCanceled(true);
                }
                JsonObject ev = new JsonObject();
                ev.addProperty("case", currentCase[0]);
                ev.addProperty("canceled", event.isCanceled());
                ctx.recordEvent("LivingDeathEvent", ev);
            });

            currentCase[0] = "death_canceled";
            cancelNext[0] = true;
            cancelPlayer.die(level.damageSources().generic());
            recordState(ctx, currentCase[0], cancelPlayer);

            currentCase[0] = "death_allowed";
            cancelNext[0] = false;
            allowPlayer.die(level.damageSources().generic());
            recordState(ctx, currentCase[0], allowPlayer);
        } finally {
            cancelPlayer.getStats().setValue(cancelPlayer, Stats.CUSTOM.get(Stats.DEATHS), 0);
            allowPlayer.getStats().setValue(allowPlayer, Stats.CUSTOM.get(Stats.DEATHS), 0);
        }
    }

    private static void recordState(ScenarioContext ctx, String caseName, ServerPlayer player) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("deathsStat", player.getStats().getValue(Stats.CUSTOM.get(Stats.DEATHS)));
        ctx.recordReturn("ServerPlayer.die", out);
    }
}
