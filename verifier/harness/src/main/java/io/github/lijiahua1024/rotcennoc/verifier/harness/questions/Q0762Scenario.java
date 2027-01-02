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
import net.minecraft.world.entity.monster.Zombie;
import net.minecraftforge.event.entity.living.PotionColorCalculationEvent;

/**
 * Q0762: {@code net/minecraft/world/entity/LivingEntity#updateInvisibilityStatus}.
 *
 * <p>Covers {@code LivingEntity.java.patch#10.1}: posting {@link PotionColorCalculationEvent} and
 * applying its {@code areParticlesHidden()} and {@code getColor()} values.
 */
public final class Q0762Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0762";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Zombie zombie = EntityType.ZOMBIE.create(level);
        if (zombie == null) {
            throw new IllegalStateException("Failed to create zombie for Q0762");
        }
        zombie.setNoAi(true);
        final String[] currentCase = new String[]{""};
        final int[] eventCount = new int[]{0};

        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((PotionColorCalculationEvent event) -> {
                if (event.getEntity() != zombie) {
                    return;
                }
                eventCount[0]++;
                JsonObject data = new JsonObject();
                data.addProperty("case", currentCase[0]);
                data.addProperty("origColor", event.getColor());
                data.addProperty("origHidden", event.areParticlesHidden());
                data.addProperty("effectCount", event.getEffects().size());
                event.setColor(0x112233);
                event.shouldHideParticles(true);
                ctx.recordEvent("PotionColorCalculationEvent", data);
            });

            currentCase[0] = "add_speed";
            eventCount[0] = 0;
            zombie.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SPEED, 200, 0, false, true));
            zombie.tick();
            recordSummary(ctx, currentCase[0], eventCount[0], zombie.isInvisible());

            currentCase[0] = "add_ambient_invisibility";
            eventCount[0] = 0;
            zombie.addEffect(new MobEffectInstance(MobEffects.INVISIBILITY, 200, 0, true, false));
            zombie.tick();
            recordSummary(ctx, currentCase[0], eventCount[0], zombie.isInvisible());

            currentCase[0] = "remove_all";
            eventCount[0] = 0;
            zombie.removeAllEffects();
            zombie.tick();
            recordSummary(ctx, currentCase[0], eventCount[0], zombie.isInvisible());
        } finally {
            zombie.discard();
        }
    }

    private static void recordSummary(ScenarioContext ctx, String caseName, int eventsFired, boolean invisible) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("eventsFired", eventsFired);
        out.addProperty("invisible", invisible);
        ctx.recordReturn("LivingEntity.updateInvisibilityStatus", out);
    }
}
