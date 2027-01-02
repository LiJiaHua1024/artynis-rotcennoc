package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Pig;
import net.minecraftforge.event.entity.living.LivingEvent;

/**
 * Q0765: {@code net/minecraft/world/entity/LivingEntity#m_8119_} (tick).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/LivingEntity.java.patch#44.1}:
 * {@code if (ForgeHooks.onLivingTick(this)) return;}.
 */
public final class Q0765Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0765";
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

        final boolean[] cancelTick = new boolean[]{false};
        final String[] currentCase = new String[]{""};
        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((LivingEvent.LivingTickEvent event) -> {
                if (event.getEntity() != pig) {
                    return;
                }
                if (cancelTick[0]) {
                    event.setCanceled(true);
                }
                JsonObject ev = new JsonObject();
                ev.addProperty("case", currentCase[0]);
                ev.addProperty("canceled", event.isCanceled());
                ctx.recordEvent("LivingTickEvent", ev);
            });

            currentCase[0] = "cancel_tick";
            cancelTick[0] = true;
            int beforeCancel = pig.tickCount;
            pig.tick();
            record(ctx, currentCase[0], pig.tickCount - beforeCancel);

            currentCase[0] = "allow_tick";
            cancelTick[0] = false;
            int beforeAllow = pig.tickCount;
            pig.tick();
            record(ctx, currentCase[0], pig.tickCount - beforeAllow);
        } finally {
            pig.discard();
        }
    }

    private static void record(ScenarioContext ctx, String caseName, int tickDelta) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("tickDelta", tickDelta);
        ctx.recordReturn("LivingEntity.tick", out);
    }
}
