package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Pig;
import net.minecraftforge.event.entity.living.MobEffectEvent;

/**
 * Q0730: {@code net/minecraft/world/entity/LivingEntity#m_21219_} (removeAllEffects).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/LivingEntity.java.patch#12.1}:
 * firing {@code MobEffectEvent.Remove} for each effect and skipping removal when canceled.
 */
public final class Q0730Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0730";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        runCase(level, "allow_all", false, false, ctx);
        runCase(level, "cancel_speed_only", true, false, ctx);
        runCase(level, "cancel_all", true, true, ctx);
        runCase(level, "no_effects", false, false, ctx);
    }

    private static void runCase(ServerLevel level, String caseName, boolean cancelSpeed,
                                boolean cancelJump, ScenarioContext ctx) {
        Pig pig = new Pig(EntityType.PIG, level);
        if (!"no_effects".equals(caseName)) {
            pig.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SPEED, 200));
            pig.addEffect(new MobEffectInstance(MobEffects.JUMP, 200));
        }

        final int[] eventCount = new int[]{0};
        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((MobEffectEvent.Remove e) -> {
                if (e.getEntity() != pig) {
                    return;
                }
                eventCount[0]++;
                if (cancelSpeed && e.getEffect() == MobEffects.MOVEMENT_SPEED) {
                    e.setCanceled(true);
                } else if (cancelJump && e.getEffect() == MobEffects.JUMP) {
                    e.setCanceled(true);
                }
            });

            boolean result = pig.removeAllEffects();
            JsonObject out = new JsonObject();
            out.addProperty("case", caseName);
            out.addProperty("result", result);
            out.addProperty("eventCount", eventCount[0]);
            out.addProperty("hasSpeedAfter", pig.hasEffect(MobEffects.MOVEMENT_SPEED));
            out.addProperty("hasJumpAfter", pig.hasEffect(MobEffects.JUMP));
            ctx.recordReturn("LivingEntity.removeAllEffects", out);
        } finally {
            pig.discard();
        }
    }
}
