package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.NbtJson;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.horse.Horse;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.entity.living.LivingEvent;

import java.util.UUID;

/**
 * Q0835: {@code net/minecraft/world/entity/animal/horse/AbstractHorse#m_245980_} (executeRidersJump).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/animal/horse/AbstractHorse.java.patch#3.1}:
 * {@code ForgeHooks.onLivingJump(this);}.
 */
public final class Q0835Scenario implements QuestionScenario {
    private static final UUID HORSE_UUID = UUID.fromString("00000000-0000-4000-8000-000000000835");

    @Override
    public String questionId() {
        return "Q0835";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        TestHorse horse = new TestHorse(level);
        horse.setUUID(HORSE_UUID);
        horse.setNoAi(true);
        horse.setYRot(0.0F);
        horse.yRotO = 0.0F;
        horse.yBodyRot = 0.0F;
        horse.yBodyRotO = 0.0F;
        horse.yHeadRot = 0.0F;
        horse.yHeadRotO = 0.0F;
        horse.setPos(QuestionArena.ORIGIN.getX() + 0.5, QuestionArena.ORIGIN.getY(), QuestionArena.ORIGIN.getZ() + 0.5);
        level.addFreshEntity(horse);

        final String[] currentCase = new String[]{""};
        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((LivingEvent.LivingJumpEvent event) -> {
                if (event.getEntity() != horse || currentCase[0].isEmpty()) {
                    return;
                }
                JsonObject ev = new JsonObject();
                ev.addProperty("case", currentCase[0]);
                ev.addProperty("motionY", NbtJson.d(horse.getDeltaMovement().y));
                ctx.recordEvent("LivingJumpEvent", ev);
            });

            runCase(ctx, horse, currentCase, "forward_jump", 0.5F, new Vec3(0.0, 0.0, 1.0));
            runCase(ctx, horse, currentCase, "stationary_jump", 0.5F, Vec3.ZERO);
        } finally {
            horse.discard();
        }
    }

    private static void runCase(ScenarioContext ctx, TestHorse horse, String[] currentCase,
                                String caseName, float power, Vec3 travelVec) {
        horse.setDeltaMovement(Vec3.ZERO);
        horse.setYRot(0.0F);
        horse.yRotO = 0.0F;
        horse.yBodyRot = 0.0F;
        horse.yHeadRot = 0.0F;
        currentCase[0] = caseName;
        horse.invokeExecuteRidersJump(power, travelVec);
        currentCase[0] = "";

        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.add("motionAfter", NbtJson.vec3(horse.getDeltaMovement()));
        ctx.recordReturn("AbstractHorse.executeRidersJump", out);
    }

    private static final class TestHorse extends Horse {
        TestHorse(Level level) {
            super(EntityType.HORSE, level);
        }

        void invokeExecuteRidersJump(float power, Vec3 travelVector) {
            this.executeRidersJump(power, travelVector);
        }
    }
}
