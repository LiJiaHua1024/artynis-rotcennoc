package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.NbtJson;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.entity.living.LivingKnockBackEvent;

/**
 * Q0720: {@code net/minecraft/world/entity/LivingEntity#knockback(double, double, double)}.
 *
 * <p>Covers {@code LivingEntity.java.patch#29.1}: posting {@link LivingKnockBackEvent}, honoring
 * cancellation, and applying modified strength/ratioX/ratioZ.
 */
public final class Q0720Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0720";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Zombie zombie = EntityType.ZOMBIE.create(level);
        if (zombie == null) {
            throw new IllegalStateException("Failed to create zombie for Q0720");
        }
        final String[] currentCase = new String[]{""};
        final boolean[] cancelEvent = new boolean[]{false};
        final boolean[] modifyEvent = new boolean[]{false};

        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((LivingKnockBackEvent event) -> {
                if (event.getEntity() != zombie) {
                    return;
                }
                if (cancelEvent[0]) {
                    event.setCanceled(true);
                } else if (modifyEvent[0]) {
                    event.setStrength(1.2F);
                    event.setRatioX(0.0);
                    event.setRatioZ(1.0);
                }
                JsonObject ev = new JsonObject();
                ev.addProperty("case", currentCase[0]);
                ev.addProperty("canceled", event.isCanceled());
                ev.addProperty("strength", NbtJson.f(event.getStrength()));
                ev.addProperty("ratioX", NbtJson.d(event.getRatioX()));
                ev.addProperty("ratioZ", NbtJson.d(event.getRatioZ()));
                ctx.recordEvent("LivingKnockBackEvent", ev);
            });

            runCase(ctx, zombie, currentCase, cancelEvent, modifyEvent, "allowed_default", false, false);
            runCase(ctx, zombie, currentCase, cancelEvent, modifyEvent, "allowed_modified", false, true);
            runCase(ctx, zombie, currentCase, cancelEvent, modifyEvent, "canceled", true, false);
        } finally {
            zombie.discard();
        }
    }

    private static void runCase(ScenarioContext ctx, Zombie zombie, String[] currentCase,
                                boolean[] cancelEvent, boolean[] modifyEvent,
                                String caseName, boolean cancel, boolean modify) {
        currentCase[0] = caseName;
        cancelEvent[0] = cancel;
        modifyEvent[0] = modify;
        zombie.setOnGround(true);
        zombie.setDeltaMovement(Vec3.ZERO);
        zombie.knockback(0.5, 1.0, 0.0);
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.add("motionAfter", NbtJson.vec3(zombie.getDeltaMovement()));
        ctx.recordReturn("LivingEntity.knockback", out);
    }
}
