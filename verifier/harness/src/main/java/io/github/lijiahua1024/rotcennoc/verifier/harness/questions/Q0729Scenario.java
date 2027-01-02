package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Pig;
import net.minecraftforge.event.entity.living.MobEffectEvent;

import java.util.UUID;

/**
 * Q0729: {@code net/minecraft/world/entity/LivingEntity#m_21217_} (tickEffects).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/LivingEntity.java.patch#9.1}:
 * {@code if (!level.isClientSide && !MinecraftForge.EVENT_BUS.post(new MobEffectEvent.Expired(this, instance)))}.
 * Note: {@code MobEffectEvent.Expired} is not cancelable in Forge 1.20.1.
 */
public final class Q0729Scenario implements QuestionScenario {
    private static final UUID PIG_UUID = UUID.fromString("00000000-0000-4000-8000-000000000729");

    @Override
    public String questionId() {
        return "Q0729";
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
        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((MobEffectEvent.Expired event) -> {
                if (event.getEntity() != pig || currentCase[0].isEmpty()) {
                    return;
                }
                JsonObject ev = new JsonObject();
                ev.addProperty("case", currentCase[0]);
                MobEffectInstance inst = event.getEffectInstance();
                ev.addProperty("effect", inst == null ? "null" : BuiltInRegistries.MOB_EFFECT.getKey(inst.getEffect()).toString());
                ctx.recordEvent("MobEffectEvent.Expired", ev);
            });

            // Case 1: duration 5 -> ticks down to 4, does not expire.
            currentCase[0] = "effect_stays_active";
            pig.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SPEED, 5, 0));
            pig.baseTick();
            recordEffectState(ctx, currentCase[0], pig);

            // Case 2: duration 1 -> ticks down to 0, expires and fires MobEffectEvent.Expired.
            pig.removeAllEffects();
            currentCase[0] = "effect_expires";
            pig.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SPEED, 1, 0));
            pig.baseTick();
            recordEffectState(ctx, currentCase[0], pig);
        } finally {
            pig.discard();
        }
    }

    private static void recordEffectState(ScenarioContext ctx, String caseName, Pig pig) {
        MobEffectInstance inst = pig.getEffect(MobEffects.MOVEMENT_SPEED);
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("hasEffect", inst != null);
        out.addProperty("duration", inst == null ? -1 : inst.getDuration());
        ctx.recordReturn("LivingEntity.tickEffects", out);
    }
}
