package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.ExperienceOrb;

import java.util.UUID;

/**
 * Q0709: {@code net/minecraft/world/entity/ExperienceOrb#m_6469_} (hurt).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/ExperienceOrb.java.patch#2.1}:
 * {@code if (level.isClientSide || isRemoved()) return false;} (MC-53850).
 */
public final class Q0709Scenario implements QuestionScenario {
    private static final UUID REMOVED_UUID = UUID.fromString("00000000-0000-4000-8000-000000000709");
    private static final UUID ALIVE_UUID = UUID.fromString("00000000-0000-4000-8000-000000000710");

    @Override
    public String questionId() {
        return "Q0709";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ExperienceOrb removedOrb = new ExperienceOrb(
                level, QuestionArena.ORIGIN.getX() + 0.5, QuestionArena.ORIGIN.getY(), QuestionArena.ORIGIN.getZ() + 0.5, 5);
        removedOrb.setUUID(REMOVED_UUID);
        removedOrb.discard();

        ExperienceOrb aliveOrb = new ExperienceOrb(
                level, QuestionArena.ORIGIN.getX() + 0.5, QuestionArena.ORIGIN.getY(), QuestionArena.ORIGIN.getZ() + 0.5, 5);
        aliveOrb.setUUID(ALIVE_UUID);
        try {
            boolean hurtRemoved = removedOrb.hurt(level.damageSources().generic(), 1.0F);
            boolean hurtAlive = aliveOrb.hurt(level.damageSources().generic(), 1.0F);

            JsonObject out = new JsonObject();
            out.addProperty("hurtRemoved", hurtRemoved);
            out.addProperty("hurtAlive", hurtAlive);
            ctx.recordReturn("ExperienceOrb.hurt", out);
        } finally {
            removedOrb.discard();
            aliveOrb.discard();
        }
    }
}
