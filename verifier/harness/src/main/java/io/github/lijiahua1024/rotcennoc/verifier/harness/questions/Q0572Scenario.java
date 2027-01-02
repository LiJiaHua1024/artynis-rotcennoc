package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.entity.vehicle.Boat;

/**
 * Q0572: {@code net/minecraft/server/level/ServerLevel#m_8662_} (tickPassenger).
 *
 * <p>Covers {@code ServerLevel.java.patch#9.1}:
 * {@code if (passenger.canUpdate()) passenger.rideTick();}.
 */
public final class Q0572Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0572";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        final boolean[] allowUpdate = new boolean[]{true};
        final int[] rideTicks = new int[]{0};

        Boat boat = new Boat(EntityType.BOAT, level);
        boat.setPos(QuestionArena.ORIGIN.getX() + 0.5, QuestionArena.ORIGIN.getY(), QuestionArena.ORIGIN.getZ() + 0.5);
        boat.setNoGravity(true);

        Pig passenger = new Pig(EntityType.PIG, level) {
            @Override
            public boolean canUpdate() {
                return allowUpdate[0];
            }

            @Override
            public void rideTick() {
                rideTicks[0]++;
                super.rideTick();
            }
        };
        passenger.setPos(QuestionArena.ORIGIN.getX() + 0.5, QuestionArena.ORIGIN.getY(), QuestionArena.ORIGIN.getZ() + 0.5);
        passenger.setNoAi(true);
        passenger.setNoGravity(true);

        try {
            level.addFreshEntity(boat);
            level.addFreshEntity(passenger);
            passenger.startRiding(boat, true);

            allowUpdate[0] = false;
            rideTicks[0] = 0;
            level.tickNonPassenger(boat);
            record(ctx, "can_update_false", rideTicks[0]);

            allowUpdate[0] = true;
            rideTicks[0] = 0;
            level.tickNonPassenger(boat);
            record(ctx, "can_update_true", rideTicks[0]);
        } finally {
            passenger.stopRiding();
            passenger.discard();
            boat.discard();
        }
    }

    private static void record(ScenarioContext ctx, String caseName, int ticks) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("rideTicks", ticks);
        ctx.recordReturn("ServerLevel.tickPassenger", out);
    }
}
