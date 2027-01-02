package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.NbtJson;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.monster.MagmaCube;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.entity.living.LivingEvent;

import java.util.UUID;

/**
 * Q0869: {@code net/minecraft/world/entity/monster/MagmaCube#m_6135_} (jumpFromGround).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/monster/MagmaCube.java.patch#1.1}:
 * {@code ForgeHooks.onLivingJump(this);}.
 */
public final class Q0869Scenario implements QuestionScenario {
    private static final UUID CUBE_UUID = UUID.fromString("00000000-0000-4000-8000-000000000869");

    @Override
    public String questionId() {
        return "Q0869";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        TestMagmaCube cube = new TestMagmaCube(level);
        cube.setUUID(CUBE_UUID);
        cube.setNoAi(true);
        cube.setDeltaMovement(Vec3.ZERO);

        final int[] count = new int[]{0};
        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((LivingEvent.LivingJumpEvent event) -> {
                if (event.getEntity() != cube) {
                    return;
                }
                count[0]++;
                JsonObject ev = new JsonObject();
                ev.addProperty("motionY", NbtJson.d(cube.getDeltaMovement().y));
                ctx.recordEvent("LivingJumpEvent", ev);
            });

            cube.invokeJumpFromGround();
        } finally {
            cube.discard();
        }

        JsonObject out = new JsonObject();
        out.addProperty("eventCount", count[0]);
        out.addProperty("motionY", NbtJson.d(cube.getDeltaMovement().y));
        ctx.recordReturn("MagmaCube.jumpFromGround", out);
    }

    private static final class TestMagmaCube extends MagmaCube {
        TestMagmaCube(Level level) {
            super(EntityType.MAGMA_CUBE, level);
        }

        void invokeJumpFromGround() {
            this.jumpFromGround();
        }
    }
}
