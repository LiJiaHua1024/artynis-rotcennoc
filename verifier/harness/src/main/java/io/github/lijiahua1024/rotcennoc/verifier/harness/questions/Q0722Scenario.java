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
import net.minecraft.world.entity.monster.Zombie;
import net.minecraftforge.event.entity.living.LivingEvent;

/**
 * Q0722: {@code net/minecraft/world/entity/LivingEntity#m_20968_} (getVisibilityPercent).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/LivingEntity.java.patch#11.1}:
 * {@code d0 = ForgeHooks.getEntityVisibilityMultiplier(this, lookingEntity, d0);}.
 */
public final class Q0722Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0722";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Pig target = new Pig(EntityType.PIG, level);
        Zombie viewer = new Zombie(EntityType.ZOMBIE, level);
        final String[] currentCase = new String[]{""};
        final double[] multiplier = new double[]{1.0D};
        final boolean[] eventFired = new boolean[]{false};

        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((LivingEvent.LivingVisibilityEvent event) -> {
                if (event.getEntity() != target) {
                    return;
                }
                eventFired[0] = true;
                if (multiplier[0] != 1.0D) {
                    event.modifyVisibility(multiplier[0]);
                }
                JsonObject ev = new JsonObject();
                ev.addProperty("case", currentCase[0]);
                ev.addProperty("modifier", NbtJson.d(event.getVisibilityModifier()));
                ev.addProperty("hasLookingEntity", event.getLookingEntity() != null);
                ctx.recordEvent("LivingVisibilityEvent", ev);
            });

            runCase(target, viewer, "modified_multiplier", 2.5D, currentCase, multiplier, eventFired, ctx);
            runCase(target, viewer, "default_multiplier", 1.0D, currentCase, multiplier, eventFired, ctx);
            runCase(target, null, "null_viewer_modified", 0.5D, currentCase, multiplier, eventFired, ctx);
        } finally {
            viewer.discard();
            target.discard();
        }
    }

    private static void runCase(Pig target, Zombie viewer, String caseName, double mult,
                                String[] currentCase, double[] multiplier, boolean[] eventFired,
                                ScenarioContext ctx) {
        currentCase[0] = caseName;
        multiplier[0] = mult;
        eventFired[0] = false;

        double percent = target.getVisibilityPercent(viewer);
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("eventFired", eventFired[0]);
        out.addProperty("visibilityPercent", NbtJson.d(percent));
        ctx.recordReturn("LivingEntity.getVisibilityPercent", out);
    }
}
