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

/**
 * Q0727: {@code net/minecraft/world/entity/LivingEntity#m_21195_} (removeEffect).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/LivingEntity.java.patch#25.1}:
 * posting {@code MobEffectEvent.Remove} and returning {@code false} when canceled.
 */
public final class Q0727Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0727";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Pig pig = EntityType.PIG.create(level);
        if (pig == null) {
            throw new IllegalStateException("Failed to create Pig");
        }
        pig.setPos(QuestionArena.ORIGIN.getX() + 0.5, QuestionArena.ORIGIN.getY(), QuestionArena.ORIGIN.getZ() + 0.5);
        pig.setNoAi(true);
        final boolean[] cancelEvent = new boolean[]{false};
        final String[] currentCase = new String[]{""};
        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((MobEffectEvent.Remove event) -> {
                if (event.getEntity() != pig) {
                    return;
                }
                if (cancelEvent[0]) {
                    event.setCanceled(true);
                }
                JsonObject ev = new JsonObject();
                ev.addProperty("case", currentCase[0]);
                ev.addProperty("canceled", event.isCanceled());
                ev.addProperty("effect", event.getEffect() == null
                        ? "null"
                        : String.valueOf(BuiltInRegistries.MOB_EFFECT.getKey(event.getEffect())));
                ctx.recordEvent("MobEffectEvent.Remove", ev);
            });

            pig.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SPEED, 200));
            currentCase[0] = "cancel_remove";
            cancelEvent[0] = true;
            boolean removedCancel = pig.removeEffect(MobEffects.MOVEMENT_SPEED);
            record(ctx, currentCase[0], removedCancel, pig.hasEffect(MobEffects.MOVEMENT_SPEED));

            currentCase[0] = "allow_remove";
            cancelEvent[0] = false;
            boolean removedAllow = pig.removeEffect(MobEffects.MOVEMENT_SPEED);
            record(ctx, currentCase[0], removedAllow, pig.hasEffect(MobEffects.MOVEMENT_SPEED));
        } finally {
            pig.discard();
        }
    }

    private static void record(ScenarioContext ctx, String caseName, boolean removed, boolean stillHasEffect) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("removed", removed);
        out.addProperty("stillHasEffect", stillHasEffect);
        ctx.recordReturn("LivingEntity.removeEffect", out);
    }
}
