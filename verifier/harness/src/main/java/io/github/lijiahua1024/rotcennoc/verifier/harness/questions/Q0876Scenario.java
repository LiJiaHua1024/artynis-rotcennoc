package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestHooks;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.monster.Slime;
import net.minecraft.world.level.Level;

/**
 * Q0876: {@code net/minecraft/world/entity/monster/Slime#m_8119_} (tick).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/monster/Slime.java.patch#1.1}:
 * calling {@code spawnCustomParticles()} when landing on ground.
 */
public final class Q0876Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0876";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        QuestionArena.clearArena(level);
        ExposedSlime customSlime = new ExposedSlime(EntityType.SLIME, level);
        customSlime.setPos(QuestionArena.ORIGIN.getX() + 0.5, QuestionArena.ORIGIN.getY(),
                QuestionArena.ORIGIN.getZ() + 0.5);
        customSlime.setOnGround(true);
        customSlime.setDeltaMovement(0.0, -0.1, 0.0);

        Slime vanillaSlime = new Slime(EntityType.SLIME, level);
        vanillaSlime.setPos(QuestionArena.ORIGIN.getX() + 0.5, QuestionArena.ORIGIN.getY(),
                QuestionArena.ORIGIN.getZ() + 0.5);
        vanillaSlime.setOnGround(true);
        vanillaSlime.setDeltaMovement(0.0, -0.1, 0.0);

        final String[] currentCase = new String[]{"custom_landing"};
        try (QuestionArena.TestHookScope hooks = QuestionArena.testHooks(ctx, () -> currentCase[0])) {
            customSlime.tick();
            JsonObject out = new JsonObject();
            out.addProperty("case", "custom_landing");
            out.addProperty("onGroundAfter", customSlime.onGround());
            ctx.recordReturn("Slime.tick", out);

            currentCase[0] = "vanilla_landing";
            vanillaSlime.tick();
            JsonObject out2 = new JsonObject();
            out2.addProperty("case", "vanilla_landing");
            out2.addProperty("onGroundAfter", vanillaSlime.onGround());
            ctx.recordReturn("Slime.tick", out2);
        } finally {
            customSlime.discard();
            vanillaSlime.discard();
            QuestionArena.clearArena(level);
        }
    }

    private static final class ExposedSlime extends Slime {
        ExposedSlime(EntityType<? extends Slime> type, Level level) {
            super(type, level);
        }

        @Override
        protected boolean spawnCustomParticles() {
            TestHooks.emit("Q0876.spawnCustomParticles", "onGround", this.onGround());
            return true;
        }
    }
}
