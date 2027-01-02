package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.vehicle.MinecartSpawner;

/**
 * Q0977: {@code net/minecraft/world/entity/vehicle/MinecartSpawner#<init>(EntityType, Level)}.
 *
 * <p>Covers {@code MinecartSpawner.java.patch#1.1}: overriding {@code BaseSpawner#getSpawnerEntity()}
 * to return {@code MinecartSpawner.this}.
 */
public final class Q0977Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0977";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        MinecartSpawner cart = EntityType.SPAWNER_MINECART.create(level);
        if (cart == null) {
            throw new IllegalStateException("Failed to create spawner minecart for Q0977");
        }
        try {
            JsonObject out = new JsonObject();
            out.addProperty("spawnerEntityMatchesSelf", cart.getSpawner().getSpawnerEntity() == cart);
            out.addProperty("spawnerEntityIsNull", cart.getSpawner().getSpawnerEntity() == null);
            ctx.recordReturn("MinecartSpawner.<init>", out);
        } finally {
            cart.discard();
        }
    }
}
