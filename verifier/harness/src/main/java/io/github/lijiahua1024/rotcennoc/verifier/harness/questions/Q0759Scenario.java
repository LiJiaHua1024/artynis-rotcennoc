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
import net.minecraft.world.entity.monster.Zombie;
import net.minecraftforge.event.entity.living.MobEffectEvent;
import net.minecraftforge.eventbus.api.Event;

/**
 * Q0759: {@code net/minecraft/world/entity/LivingEntity#canBeAffected(MobEffectInstance)}.
 *
 * <p>Covers {@code LivingEntity.java.patch#14.1}: posting {@link MobEffectEvent.Applicable} and
 * honoring {@code ALLOW}, {@code DENY}, and {@code DEFAULT} results.
 */
public final class Q0759Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0759";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Zombie zombie = EntityType.ZOMBIE.create(level);
        if (zombie == null) {
            throw new IllegalStateException("Failed to create zombie for Q0759");
        }
        final String[] currentCase = new String[]{""};
        final Event.Result[] forcedResult = new Event.Result[]{Event.Result.DEFAULT};

        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((MobEffectEvent.Applicable event) -> {
                if (event.getEntity() != zombie) {
                    return;
                }
                event.setResult(forcedResult[0]);
                JsonObject data = new JsonObject();
                data.addProperty("case", currentCase[0]);
                data.addProperty("effect", BuiltInRegistries.MOB_EFFECT.getKey(event.getEffectInstance().getEffect()).toString());
                data.addProperty("result", event.getResult().name());
                ctx.recordEvent("MobEffectEvent.Applicable", data);
            });

            runCase(ctx, currentCase, forcedResult, zombie, "default_poison_undead",
                    Event.Result.DEFAULT, new MobEffectInstance(MobEffects.POISON, 100));
            runCase(ctx, currentCase, forcedResult, zombie, "allow_poison_undead",
                    Event.Result.ALLOW, new MobEffectInstance(MobEffects.POISON, 100));
            runCase(ctx, currentCase, forcedResult, zombie, "deny_speed_undead",
                    Event.Result.DENY, new MobEffectInstance(MobEffects.MOVEMENT_SPEED, 100));
            runCase(ctx, currentCase, forcedResult, zombie, "default_speed_undead",
                    Event.Result.DEFAULT, new MobEffectInstance(MobEffects.MOVEMENT_SPEED, 100));
        } finally {
            zombie.discard();
        }
    }

    private static void runCase(ScenarioContext ctx, String[] currentCase, Event.Result[] forcedResult,
                                Zombie zombie, String caseName, Event.Result result, MobEffectInstance effect) {
        currentCase[0] = caseName;
        forcedResult[0] = result;
        boolean affected = zombie.canBeAffected(effect);
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("affected", affected);
        ctx.recordReturn("LivingEntity.canBeAffected", out);
    }
}
