package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.NbtJson;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LightningBolt;
import net.minecraft.world.entity.monster.Zombie;

/**
 * Q0701: {@code net/minecraft/world/entity/Entity#m_8038_} (thunderHit).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/Entity.java.patch#27.1}:
 * hurting the entity for {@code lightningBolt.getDamage()} instead of hardcoded {@code 5.0F}.
 */
public final class Q0701Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0701";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Zombie zombie = EntityType.ZOMBIE.create(level);
        LightningBolt bolt = EntityType.LIGHTNING_BOLT.create(level);
        if (zombie == null || bolt == null) {
            throw new IllegalStateException("Failed to create Zombie or LightningBolt");
        }
        zombie.setPos(QuestionArena.ORIGIN.getX() + 0.5, QuestionArena.ORIGIN.getY(), QuestionArena.ORIGIN.getZ() + 0.5);
        zombie.setNoAi(true);
        zombie.setNoGravity(true);
        try {
            zombie.setHealth(20.0f);
            bolt.setDamage(9.0f);
            zombie.thunderHit(level, bolt);
            JsonObject out = new JsonObject();
            out.addProperty("boltDamage", NbtJson.f(bolt.getDamage()));
            out.addProperty("healthAfter", NbtJson.f(zombie.getHealth()));
            ctx.recordReturn("Entity.thunderHit", out);
        } finally {
            zombie.discard();
            bolt.discard();
        }
    }
}
