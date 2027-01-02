package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestHooks;
import io.github.lijiahua1024.rotcennoc.verifier.harness.NbtJson;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

/**
 * Q1199: {@code net/minecraft/world/level/block/Block#m_5548_} (updateEntityAfterFallOn).
 *
 * <p>Covers {@code patches/net/minecraft/world/level/block/Block.java.patch#8.1}:
 * Forge applies {@code setDeltaMovement(getDeltaMovement().multiply(1.0, 0.0, 1.0))} a second time.
 */
public final class Q1199Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q1199";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        final String[] currentCase = new String[]{"update_after_fall_on"};
        Pig pig = new Pig(EntityType.PIG, level) {
            @Override
            public void setDeltaMovement(Vec3 motion) {
                super.setDeltaMovement(motion);
                TestHooks.emit("Q1199.setDeltaMovement",
                        "x", motion.x, "y", motion.y, "z", motion.z);
            }
        };
        try (QuestionArena.TestHookScope hooks = QuestionArena.testHooks(ctx, () -> currentCase[0])) {
            pig.setDeltaMovement(new Vec3(0.5D, -1.2D, -0.25D));
            currentCase[0] = "call_update";
            Blocks.STONE.updateEntityAfterFallOn(level, pig);

            JsonObject out = new JsonObject();
            out.add("motionAfter", NbtJson.vec3(pig.getDeltaMovement()));
            ctx.recordReturn("Block.updateEntityAfterFallOn", out);
        } finally {
            pig.discard();
        }
    }
}
