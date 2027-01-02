package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.NbtJson;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Pig;
import net.minecraftforge.event.entity.living.LivingDamageEvent;
import net.minecraftforge.event.entity.living.LivingHurtEvent;

import java.util.UUID;

/**
 * Q0754: {@code net/minecraft/world/entity/LivingEntity#m_6475_} (actuallyHurt).
 *
 * <p>Covers both Forge edits in {@code patches/net/minecraft/world/entity/LivingEntity.java.patch}:
 * <ul>
 *   <li>#34.1: {@code amount = ForgeHooks.onLivingHurt(...); if (amount <= 0) return;}</li>
 *   <li>#35.1: {@code f1 = ForgeHooks.onLivingDamage(..., f1);}</li>
 * </ul>
 */
public final class Q0754Scenario implements QuestionScenario {
    private static final UUID PIG_UUID = UUID.fromString("00000000-0000-4000-8000-000000000754");

    @Override
    public String questionId() {
        return "Q0754";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Pig pig = new Pig(EntityType.PIG, level);
        pig.setUUID(PIG_UUID);
        pig.setNoAi(true);
        pig.setNoGravity(true);
        pig.setPos(QuestionArena.ORIGIN.getX() + 0.5, QuestionArena.ORIGIN.getY(), QuestionArena.ORIGIN.getZ() + 0.5);
        level.addFreshEntity(pig);

        final String[] currentCase = new String[]{""};
        final float[] hurtOverride = new float[]{-1.0F};
        final boolean[] cancelHurt = new boolean[]{false};
        final float[] damageOverride = new float[]{-1.0F};
        final boolean[] cancelDamage = new boolean[]{false};

        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((LivingHurtEvent event) -> {
                if (event.getEntity() != pig || currentCase[0].isEmpty()) {
                    return;
                }
                float orig = event.getAmount();
                if (cancelHurt[0]) {
                    event.setCanceled(true);
                } else if (hurtOverride[0] >= 0.0F) {
                    event.setAmount(hurtOverride[0]);
                }
                JsonObject ev = new JsonObject();
                ev.addProperty("case", currentCase[0]);
                ev.addProperty("origAmount", NbtJson.f(orig));
                ev.addProperty("afterAmount", NbtJson.f(event.getAmount()));
                ev.addProperty("canceled", event.isCanceled());
                ctx.recordEvent("LivingHurtEvent", ev);
            });

            events.on((LivingDamageEvent event) -> {
                if (event.getEntity() != pig || currentCase[0].isEmpty()) {
                    return;
                }
                float orig = event.getAmount();
                if (cancelDamage[0]) {
                    event.setCanceled(true);
                } else if (damageOverride[0] >= 0.0F) {
                    event.setAmount(damageOverride[0]);
                }
                JsonObject ev = new JsonObject();
                ev.addProperty("case", currentCase[0]);
                ev.addProperty("origAmount", NbtJson.f(orig));
                ev.addProperty("afterAmount", NbtJson.f(event.getAmount()));
                ev.addProperty("canceled", event.isCanceled());
                ctx.recordEvent("LivingDamageEvent", ev);
            });

            runCase(level, ctx, pig, currentCase, hurtOverride, cancelHurt, damageOverride, cancelDamage,
                    "normal_hurt", 6.0F, -1.0F, false, -1.0F, false);
            runCase(level, ctx, pig, currentCase, hurtOverride, cancelHurt, damageOverride, cancelDamage,
                    "hurt_modified", 6.0F, 3.0F, false, -1.0F, false);
            runCase(level, ctx, pig, currentCase, hurtOverride, cancelHurt, damageOverride, cancelDamage,
                    "hurt_canceled", 6.0F, -1.0F, true, -1.0F, false);
            runCase(level, ctx, pig, currentCase, hurtOverride, cancelHurt, damageOverride, cancelDamage,
                    "hurt_zeroed", 6.0F, 0.0F, false, -1.0F, false);
            runCase(level, ctx, pig, currentCase, hurtOverride, cancelHurt, damageOverride, cancelDamage,
                    "damage_modified", 6.0F, -1.0F, false, 2.0F, false);
            runCase(level, ctx, pig, currentCase, hurtOverride, cancelHurt, damageOverride, cancelDamage,
                    "damage_canceled", 6.0F, -1.0F, false, -1.0F, true);
        } finally {
            pig.discard();
        }
    }

    private static void runCase(ServerLevel level, ScenarioContext ctx, Pig pig,
                                String[] currentCase, float[] hurtOverride, boolean[] cancelHurt,
                                float[] damageOverride, boolean[] cancelDamage,
                                String caseName, float inputAmount,
                                float setHurt, boolean doCancelHurt,
                                float setDamage, boolean doCancelDamage) {
        pig.setHealth(10.0F);
        pig.invulnerableTime = 0;
        hurtOverride[0] = setHurt;
        cancelHurt[0] = doCancelHurt;
        damageOverride[0] = setDamage;
        cancelDamage[0] = doCancelDamage;
        currentCase[0] = caseName;
        boolean returned = pig.hurt(level.damageSources().generic(), inputAmount);
        currentCase[0] = "";

        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("returned", returned);
        out.addProperty("healthAfter", NbtJson.f(pig.getHealth()));
        ctx.recordReturn("LivingEntity.actuallyHurt", out);
    }
}
