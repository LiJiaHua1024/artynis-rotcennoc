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
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.entity.living.LivingEvent;

/**
 * Q0750: {@code net/minecraft/world/entity/LivingEntity#m_6135_} (jumpFromGround).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/LivingEntity.java.patch#38.1}:
 * calling {@code ForgeHooks.onLivingJump(this)}.
 */
public final class Q0750Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0750";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        var pig = new Pig(EntityType.PIG, level) {
            @Override
            public void jumpFromGround() {
                super.jumpFromGround();
            }
        };
        pig.setPos(QuestionArena.ORIGIN.getX() + 0.5, QuestionArena.ORIGIN.getY(), QuestionArena.ORIGIN.getZ() + 0.5);
        pig.setNoAi(true);
        pig.setNoGravity(true);

        final int[] eventCount = new int[]{0};
        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((LivingEvent.LivingJumpEvent event) -> {
                if (event.getEntity() != pig) {
                    return;
                }
                eventCount[0]++;
                Vec3 dm = pig.getDeltaMovement();
                pig.setDeltaMovement(dm.x, dm.y + 0.25, dm.z);
                JsonObject ev = new JsonObject();
                ev.addProperty("count", eventCount[0]);
                ev.addProperty("yAfterAdjust", NbtJson.d(pig.getDeltaMovement().y));
                ctx.recordEvent("LivingJumpEvent", ev);
            });

            pig.setDeltaMovement(Vec3.ZERO);
            pig.jumpFromGround();
            JsonObject out = new JsonObject();
            out.addProperty("eventCount", eventCount[0]);
            out.addProperty("finalY", NbtJson.d(pig.getDeltaMovement().y));
            ctx.recordReturn("LivingEntity.jumpFromGround", out);
        } finally {
            pig.discard();
        }
    }
}
