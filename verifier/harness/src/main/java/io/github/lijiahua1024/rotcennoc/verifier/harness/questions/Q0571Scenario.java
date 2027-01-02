package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestHooks;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Pig;

/**
 * Q0571: {@code net/minecraft/server/level/ServerLevel#m_8647_} (tickNonPassenger).
 *
 * <p>Covers {@code patches/net/minecraft/server/level/ServerLevel.java.patch#8.1}:
 * {@code if (entity.canUpdate()) entity.tick();}.
 */
public final class Q0571Scenario implements QuestionScenario {
    private static final class ProbePig extends Pig {
        ProbePig(ServerLevel level, boolean allowUpdate) {
            super(EntityType.PIG, level);
            this.setNoGravity(allowUpdate);
        }

        @Override
        public boolean canUpdate() {
            return this.isNoGravity();
        }

        @Override
        public void tick() {
            TestHooks.emit("Q0571.tick", "allowUpdate", this.isNoGravity());
        }
    }

    @Override
    public String questionId() {
        return "Q0571";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ProbePig blocked = new ProbePig(level, false);
        ProbePig allowed = new ProbePig(level, true);
        final String[] currentCase = new String[]{""};
        try (QuestionArena.TestHookScope hooks = QuestionArena.testHooks(ctx, () -> currentCase[0])) {
            currentCase[0] = "can_update_false";
            level.tickNonPassenger(blocked);
            record(ctx, currentCase[0]);

            currentCase[0] = "can_update_true";
            level.tickNonPassenger(allowed);
            record(ctx, currentCase[0]);
        } finally {
            allowed.discard();
            blocked.discard();
        }
    }

    private static void record(ScenarioContext ctx, String caseName) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("done", true);
        ctx.recordReturn("ServerLevel.tickNonPassenger", out);
    }
}
