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
import net.minecraft.world.entity.monster.Spider;
import net.minecraftforge.event.entity.living.MobEffectEvent;
import net.minecraftforge.eventbus.api.Event;

import java.util.UUID;

/**
 * Q0877: {@code net/minecraft/world/entity/monster/Spider#m_7301_} (canBeAffected).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/monster/Spider.java.patch#1.1}:
 * firing {@code MobEffectEvent.Applicable} for {@code MobEffects.POISON}.
 */
public final class Q0877Scenario implements QuestionScenario {
    private static final UUID SPIDER_UUID = UUID.fromString("00000000-0000-4000-8000-000000000877");

    @Override
    public String questionId() {
        return "Q0877";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Spider spider = new Spider(EntityType.SPIDER, level);
        spider.setUUID(SPIDER_UUID);
        spider.setNoAi(true);

        final String[] currentCase = new String[]{""};
        final Event.Result[] desired = new Event.Result[]{Event.Result.DEFAULT};
        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((MobEffectEvent.Applicable event) -> {
                if (event.getEntity() != spider || currentCase[0].isEmpty()) {
                    return;
                }
                event.setResult(desired[0]);
                JsonObject ev = new JsonObject();
                ev.addProperty("case", currentCase[0]);
                ev.addProperty("effect", BuiltInRegistries.MOB_EFFECT.getKey(event.getEffectInstance().getEffect()).toString());
                ev.addProperty("resultSet", desired[0].name());
                ctx.recordEvent("MobEffectEvent.Applicable", ev);
            });

            runCase(ctx, spider, currentCase, desired, "poison_default",
                    new MobEffectInstance(MobEffects.POISON, 100), Event.Result.DEFAULT);
            runCase(ctx, spider, currentCase, desired, "poison_allow",
                    new MobEffectInstance(MobEffects.POISON, 100), Event.Result.ALLOW);
            runCase(ctx, spider, currentCase, desired, "poison_deny",
                    new MobEffectInstance(MobEffects.POISON, 100), Event.Result.DENY);
            runCase(ctx, spider, currentCase, desired, "speed_default",
                    new MobEffectInstance(MobEffects.MOVEMENT_SPEED, 100), Event.Result.DEFAULT);
        } finally {
            spider.discard();
        }
    }

    private static void runCase(ScenarioContext ctx, Spider spider, String[] currentCase,
                                Event.Result[] desired, String caseName,
                                MobEffectInstance effect, Event.Result result) {
        currentCase[0] = caseName;
        desired[0] = result;
        boolean applicable = spider.canBeAffected(effect);
        currentCase[0] = "";

        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("applicable", applicable);
        ctx.recordReturn("Spider.canBeAffected", out);
    }
}
