package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Pig;

/**
 * Q0691: {@code net/minecraft/world/entity/Entity#m_5677_} (getTypeName).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/Entity.java.patch#28.1}:
 * calling {@code this.getType().getDescription()} instead of {@code this.type.getDescription()}.
 */
public final class Q0691Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0691";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Pig overridden = new Pig(EntityType.PIG, level) {
            @Override
            public EntityType<?> getType() {
                return EntityType.COW;
            }
        };
        Pig plain = new Pig(EntityType.PIG, level);
        try {
            record(ctx, "overridden_get_type", overridden.getName().getString());
            record(ctx, "plain_pig", plain.getName().getString());
        } finally {
            overridden.discard();
            plain.discard();
        }
    }

    private static void record(ScenarioContext ctx, String caseName, String name) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("name", name);
        ctx.recordReturn("Entity.getTypeName", out);
    }
}
