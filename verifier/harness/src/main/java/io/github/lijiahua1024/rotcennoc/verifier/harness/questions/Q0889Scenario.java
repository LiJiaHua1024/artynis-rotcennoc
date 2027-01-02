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
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.ZombifiedPiglin;
import net.minecraft.world.entity.monster.piglin.Piglin;
import net.minecraftforge.event.entity.living.LivingConversionEvent;

import java.util.List;

/**
 * Question Q0889:
 * {@code net/minecraft/world/entity/monster/piglin/AbstractPiglin#m_8063_} (finishConversion).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/monster/piglin/AbstractPiglin.java.patch#2.1}:
 * {@code ForgeEventFactory.onLivingConvert(this, zombifiedpiglin)} firing {@link LivingConversionEvent.Post}.
 */
public final class Q0889Scenario implements QuestionScenario {
    private static final class ExposedPiglin extends Piglin {
        ExposedPiglin(ServerLevel level) {
            super(EntityType.PIGLIN, level);
        }

        void triggerFinishConversion(ServerLevel level) {
            super.finishConversion(level);
        }
    }

    @Override
    public String questionId() {
        return "Q0889";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        QuestionArena.clearArena(level);
        ExposedPiglin piglin = new ExposedPiglin(level);
        piglin.setPos(QuestionArena.ORIGIN.getX() + 0.5, QuestionArena.ORIGIN.getY(), QuestionArena.ORIGIN.getZ() + 0.5);
        piglin.setNoAi(true);
        piglin.setPersistenceRequired();
        level.addFreshEntity(piglin);

        final LivingEntity[] converted = new LivingEntity[]{null};
        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((LivingConversionEvent.Post event) -> {
                if (event.getEntity() != piglin) {
                    return;
                }
                LivingEntity outcome = event.getOutcome();
                converted[0] = outcome;
                MobEffectInstance confusion = outcome.getEffect(MobEffects.CONFUSION);
                JsonObject ev = new JsonObject();
                ev.addProperty("sourceType", BuiltInRegistries.ENTITY_TYPE.getKey(event.getEntity().getType()).toString());
                ev.addProperty("outcomeType", BuiltInRegistries.ENTITY_TYPE.getKey(outcome.getType()).toString());
                ev.addProperty("outcomeHasConfusion", confusion != null);
                ev.addProperty("confusionDuration", confusion != null ? confusion.getDuration() : -1);
                ev.addProperty("confusionAmplifier", confusion != null ? confusion.getAmplifier() : -1);
                ctx.recordEvent("LivingConversionEvent.Post", ev);
            });

            piglin.triggerFinishConversion(level);

            List<ZombifiedPiglin> spawned = level.getEntitiesOfClass(ZombifiedPiglin.class, QuestionArena.ARENA_BOX);
            JsonObject out = new JsonObject();
            out.addProperty("sourceRemoved", piglin.isRemoved());
            out.addProperty("postEventFired", converted[0] != null);
            out.addProperty("spawnedZombifiedPiglinCount", spawned.size());
            if (!spawned.isEmpty()) {
                out.addProperty("spawnedHasConfusion", spawned.get(0).hasEffect(MobEffects.CONFUSION));
            }
            ctx.recordReturn("AbstractPiglin.finishConversion", out);
        } finally {
            piglin.discard();
            if (converted[0] != null) {
                converted[0].discard();
            }
            QuestionArena.clearArena(level);
        }
    }
}
