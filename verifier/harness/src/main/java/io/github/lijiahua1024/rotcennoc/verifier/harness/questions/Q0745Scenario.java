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
import net.minecraftforge.event.entity.living.LivingHealEvent;

/**
 * Q0745: {@code net/minecraft/world/entity/LivingEntity#m_5634_} (heal).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/LivingEntity.java.patch#16.1}:
 * {@code amount = ForgeEventFactory.onLivingHeal(this, amount); if (amount <= 0) return;}.
 */
public final class Q0745Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0745";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Pig pig = EntityType.PIG.create(level);
        if (pig == null) {
            throw new IllegalStateException("Failed to create Pig");
        }
        pig.setPos(QuestionArena.ORIGIN.getX() + 0.5, QuestionArena.ORIGIN.getY(), QuestionArena.ORIGIN.getZ() + 0.5);
        pig.setNoAi(true);
        pig.setNoGravity(true);

        final String[] currentCase = new String[]{""};
        final int[] mode = new int[]{0}; // 0=allow, 1=add2, 2=cancel, 3=setNeg2

        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((LivingHealEvent event) -> {
                if (event.getEntity() != pig) {
                    return;
                }
                float origAmount = event.getAmount();
                if (mode[0] == 1) {
                    event.setAmount(origAmount + 2.0f);
                } else if (mode[0] == 2) {
                    event.setCanceled(true);
                } else if (mode[0] == 3) {
                    event.setAmount(-2.0f);
                }
                JsonObject ev = new JsonObject();
                ev.addProperty("case", currentCase[0]);
                ev.addProperty("origAmount", NbtJson.f(origAmount));
                ev.addProperty("newAmount", NbtJson.f(event.getAmount()));
                ev.addProperty("canceled", event.isCanceled());
                ctx.recordEvent("LivingHealEvent", ev);
            });

            runCase(ctx, pig, currentCase, mode, "allow_positive", 0, 3.0f);
            runCase(ctx, pig, currentCase, mode, "modify_add_two", 1, 3.0f);
            runCase(ctx, pig, currentCase, mode, "cancel_event", 2, 3.0f);
            runCase(ctx, pig, currentCase, mode, "set_negative_amount", 3, 3.0f);
            runCase(ctx, pig, currentCase, mode, "zero_amount", 0, 0.0f);
            runCase(ctx, pig, currentCase, mode, "negative_amount", 0, -1.5f);
        } finally {
            pig.discard();
        }
    }

    private static void runCase(ScenarioContext ctx, Pig pig, String[] currentCase, int[] mode,
                                String caseName, int eventMode, float healAmount) {
        currentCase[0] = caseName;
        mode[0] = eventMode;
        pig.setHealth(4.0f);
        pig.heal(healAmount);
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("healAmount", NbtJson.f(healAmount));
        out.addProperty("healthAfter", NbtJson.f(pig.getHealth()));
        ctx.recordReturn("LivingEntity.heal", out);
    }
}
