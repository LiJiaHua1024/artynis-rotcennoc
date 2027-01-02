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
import net.minecraftforge.event.entity.living.LivingAttackEvent;

/**
 * Q0926: {@code net/minecraft/world/entity/player/Player#hurt(DamageSource, float)}.
 *
 * <p>Covers {@code Player.java.patch#12.1}:
 * {@code if (!ForgeHooks.onPlayerAttack(this, source, amount)) return false;}.
 */
public final class Q0926Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0926";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q0926Player", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);
        final String[] currentCase = new String[]{""};
        final boolean[] cancelEvent = new boolean[]{false};

        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((LivingAttackEvent event) -> {
                if (event.getEntity() != player) {
                    return;
                }
                if (cancelEvent[0]) {
                    event.setCanceled(true);
                }
                JsonObject data = new JsonObject();
                data.addProperty("case", currentCase[0]);
                data.addProperty("source", event.getSource().getMsgId());
                data.addProperty("amount", NbtJson.f(event.getAmount()));
                data.addProperty("canceled", event.isCanceled());
                ctx.recordEvent("LivingAttackEvent", data);
            });

            currentCase[0] = "attack_allowed";
            cancelEvent[0] = false;
            player.invulnerableTime = 0;
            player.setHealth(player.getMaxHealth());
            boolean allowedResult = player.hurt(level.damageSources().fellOutOfWorld(), 2.0F);
            recordResult(ctx, currentCase[0], allowedResult, player.getHealth());

            currentCase[0] = "attack_canceled";
            cancelEvent[0] = true;
            player.invulnerableTime = 0;
            player.setHealth(player.getMaxHealth());
            boolean canceledResult = player.hurt(level.damageSources().fellOutOfWorld(), 3.0F);
            recordResult(ctx, currentCase[0], canceledResult, player.getHealth());
        } finally {
            player.invulnerableTime = 0;
            player.setHealth(player.getMaxHealth());
        }
    }

    private static void recordResult(ScenarioContext ctx, String caseName, boolean returned, float healthAfter) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("returned", returned);
        out.addProperty("healthAfter", NbtJson.f(healthAfter));
        ctx.recordReturn("Player.hurt", out);
    }
}
