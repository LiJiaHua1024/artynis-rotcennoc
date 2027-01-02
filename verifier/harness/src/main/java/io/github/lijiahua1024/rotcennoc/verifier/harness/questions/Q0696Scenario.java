package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.monster.Zombie;

/**
 * Q0696: {@code net/minecraft/world/entity/Entity#rideTick}.
 *
 * <p>Covers {@code Entity.java.patch#22.1}: guarding {@code this.tick()} with {@code if (canUpdate())}.
 */
public final class Q0696Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0696";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        final int[] tickCount = new int[]{0};
        Zombie rider = new Zombie(EntityType.ZOMBIE, level) {
            @Override
            public void tick() {
                tickCount[0]++;
                super.tick();
            }
        };

        try {
            rider.canUpdate(false);
            tickCount[0] = 0;
            rider.rideTick();
            JsonObject disabledOut = new JsonObject();
            disabledOut.addProperty("case", "can_update_false");
            disabledOut.addProperty("ticksRan", tickCount[0]);
            ctx.recordReturn("Entity.rideTick", disabledOut);

            rider.canUpdate(true);
            tickCount[0] = 0;
            rider.rideTick();
            JsonObject enabledOut = new JsonObject();
            enabledOut.addProperty("case", "can_update_true");
            enabledOut.addProperty("ticksRan", tickCount[0]);
            ctx.recordReturn("Entity.rideTick", enabledOut);
        } finally {
            rider.discard();
        }
    }
}
