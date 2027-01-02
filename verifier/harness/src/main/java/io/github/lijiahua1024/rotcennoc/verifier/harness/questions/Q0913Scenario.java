package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.NbtJson;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;
import net.minecraftforge.event.entity.player.PlayerFlyableFallEvent;

/**
 * Q0913: {@code net/minecraft/world/entity/player/Player#causeFallDamage}.
 *
 * <p>Covers {@code Player.java.patch#31.1}: calling
 * {@code ForgeEventFactory.onPlayerFall(this, fallDistance, fallDistance)} when {@code mayfly}.
 */
public final class Q0913Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0913";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q0913Player", QuestionArena.ORIGIN, GameType.CREATIVE, ctx);
        final String[] currentCase = new String[]{""};
        final int[] eventCount = new int[]{0};

        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((PlayerFlyableFallEvent event) -> {
                if (event.getEntity() != player) {
                    return;
                }
                eventCount[0]++;
                JsonObject ev = new JsonObject();
                ev.addProperty("case", currentCase[0]);
                ev.addProperty("distance", NbtJson.f(event.getDistance()));
                ev.addProperty("multiplier", NbtJson.f(event.getMultiplier()));
                ctx.recordEvent("PlayerFlyableFallEvent", ev);
            });

            currentCase[0] = "creative_mayfly_fall";
            eventCount[0] = 0;
            player.gameMode.changeGameModeForPlayer(GameType.CREATIVE);
            boolean creativeRet = player.causeFallDamage(6.0F, 1.5F, level.damageSources().fall());
            recordResult(ctx, currentCase[0], creativeRet, eventCount[0], player.getHealth());

            currentCase[0] = "survival_no_mayfly_fall";
            eventCount[0] = 0;
            player.gameMode.changeGameModeForPlayer(GameType.SURVIVAL);
            player.invulnerableTime = 0;
            player.setHealth(player.getMaxHealth());
            boolean survivalRet = player.causeFallDamage(5.0F, 1.0F, level.damageSources().fall());
            recordResult(ctx, currentCase[0], survivalRet, eventCount[0], player.getHealth());
        } finally {
            player.invulnerableTime = 0;
            player.setHealth(player.getMaxHealth());
            player.gameMode.changeGameModeForPlayer(GameType.SURVIVAL);
        }
    }

    private static void recordResult(ScenarioContext ctx, String caseName, boolean returned,
                                     int eventsFired, float healthAfter) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("returned", returned);
        out.addProperty("eventsFired", eventsFired);
        out.addProperty("healthAfter", NbtJson.f(healthAfter));
        ctx.recordReturn("Player.causeFallDamage", out);
    }
}
