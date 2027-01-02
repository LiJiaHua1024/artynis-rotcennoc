package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.boss.EnderDragonPart;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;

/**
 * Q0844: {@code net/minecraft/world/entity/boss/enderdragon/EnderDragon#m_20234_} (setId).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/boss/enderdragon/EnderDragon.java.patch#1.1}:
 * assigning successor entity IDs to every {@link EnderDragonPart} inside {@code setId(int)}.
 */
public final class Q0844Scenario implements QuestionScenario {
    private static final int TEST_ID = 12345;

    @Override
    public String questionId() {
        return "Q0844";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        EnderDragon dragon = new EnderDragon(EntityType.ENDER_DRAGON, level);
        try {
            dragon.setId(TEST_ID);
            EnderDragonPart[] parts = dragon.getSubEntities();
            JsonArray offsets = new JsonArray();
            for (EnderDragonPart part : parts) {
                offsets.add(part.getId() - TEST_ID);
            }
            JsonObject out = new JsonObject();
            out.addProperty("dragonId", dragon.getId());
            out.addProperty("partCount", parts.length);
            out.add("partOffsets", offsets);
            ctx.recordReturn("EnderDragon.setId", out);
        } finally {
            dragon.discard();
        }
    }
}
