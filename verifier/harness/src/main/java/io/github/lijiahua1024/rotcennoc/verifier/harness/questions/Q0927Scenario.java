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
import net.minecraftforge.event.entity.living.LivingDamageEvent;
import net.minecraftforge.event.entity.living.LivingHurtEvent;

/**
 * Q0927: {@code net/minecraft/world/entity/player/Player#m_6475_} (actuallyHurt).
 *
 * <p>Covers both Forge edits in {@code Player.java.patch}:
 * <ul>
 *   <li>#16.1: {@code amount = ForgeHooks.onLivingHurt(...); if (amount <= 0) return;}</li>
 *   <li>#16.2: {@code f1 = ForgeHooks.onLivingDamage(...);}</li>
 * </ul>
 */
public final class Q0927Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0927";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q0927Player", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);
        final String[] currentCase = new String[]{""};
        final String[] mode = new String[]{"default"};

        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((LivingHurtEvent event) -> {
                if (event.getEntity() != player) {
                    return;
                }
                if ("hurt_modify".equals(mode[0])) {
                    event.setAmount(event.getAmount() + 3.0F);
                } else if ("hurt_cancel".equals(mode[0])) {
                    event.setCanceled(true);
                } else if ("hurt_zero".equals(mode[0])) {
                    event.setAmount(0.0F);
                }
                JsonObject data = new JsonObject();
                data.addProperty("case", currentCase[0]);
                data.addProperty("amount", NbtJson.f(event.getAmount()));
                data.addProperty("canceled", event.isCanceled());
                ctx.recordEvent("LivingHurtEvent", data);
            });

            events.on((LivingDamageEvent event) -> {
                if (event.getEntity() != player) {
                    return;
                }
                if ("damage_modify".equals(mode[0])) {
                    event.setAmount(event.getAmount() * 0.5F);
                } else if ("damage_cancel".equals(mode[0])) {
                    event.setCanceled(true);
                }
                JsonObject data = new JsonObject();
                data.addProperty("case", currentCase[0]);
                data.addProperty("amount", NbtJson.f(event.getAmount()));
                data.addProperty("canceled", event.isCanceled());
                ctx.recordEvent("LivingDamageEvent", data);
            });

            runCase(level, player, ctx, currentCase, mode, "default", 6.0F, 2.0F);
            runCase(level, player, ctx, currentCase, mode, "hurt_modify", 6.0F, 2.0F);
            runCase(level, player, ctx, currentCase, mode, "hurt_zero", 6.0F, 2.0F);
            runCase(level, player, ctx, currentCase, mode, "hurt_cancel", 6.0F, 2.0F);
            runCase(level, player, ctx, currentCase, mode, "damage_modify", 6.0F, 2.0F);
            runCase(level, player, ctx, currentCase, mode, "damage_cancel", 6.0F, 2.0F);
        } finally {
            resetPlayer(player);
        }
    }

    private static void runCase(ServerLevel level, ServerPlayer player, ScenarioContext ctx,
                                String[] currentCase, String[] mode, String caseName,
                                float damage, float absorption) {
        resetPlayer(player);
        player.setAbsorptionAmount(absorption);
        currentCase[0] = caseName;
        mode[0] = caseName;

        boolean hurtResult = player.hurt(level.damageSources().fall(), damage);

        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("hurtReturned", hurtResult);
        out.addProperty("healthAfter", NbtJson.f(player.getHealth()));
        out.addProperty("absorptionAfter", NbtJson.f(player.getAbsorptionAmount()));
        ctx.recordReturn("Player.actuallyHurt", out);
    }

    private static void resetPlayer(ServerPlayer player) {
        player.setInvulnerable(false);
        player.invulnerableTime = 0;
        player.hurtTime = 0;
        player.hurtDuration = 0;
        player.setHealth(player.getMaxHealth());
        player.setAbsorptionAmount(0.0F);
    }
}
