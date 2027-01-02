package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.MushroomCow;

/**
 * Q0822: {@code net/minecraft/world/entity/animal/MushroomCow#m_7380_} (addAdditionalSaveData).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/animal/MushroomCow.java.patch#5.1}:
 * calling {@code ForgeHooks.saveMobEffect(tag, "forge:effect_id", effect)} when effect is non-null.
 */
public final class Q0822Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0822";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        MushroomCow cow = EntityType.MOOSHROOM.create(level);
        if (cow == null) {
            throw new IllegalStateException("Failed to create MushroomCow");
        }
        cow.setPos(QuestionArena.ORIGIN.getX() + 0.5, QuestionArena.ORIGIN.getY(), QuestionArena.ORIGIN.getZ() + 0.5);
        try {
            CompoundTag emptyOut = new CompoundTag();
            cow.addAdditionalSaveData(emptyOut);
            JsonObject resEmpty = new JsonObject();
            resEmpty.addProperty("case", "no_effect");
            resEmpty.addProperty("hasForgeEffectId", emptyOut.contains("forge:effect_id"));
            ctx.recordReturn("MushroomCow.addAdditionalSaveData", resEmpty);

            CompoundTag input = new CompoundTag();
            input.putByte("EffectId", (byte) 1);
            input.putInt("EffectDuration", 160);
            cow.readAdditionalSaveData(input);

            CompoundTag withEffectOut = new CompoundTag();
            cow.addAdditionalSaveData(withEffectOut);
            JsonObject resWith = new JsonObject();
            resWith.addProperty("case", "with_effect");
            resWith.addProperty("hasForgeEffectId", withEffectOut.contains("forge:effect_id"));
            resWith.addProperty("forgeEffectId", withEffectOut.getString("forge:effect_id"));
            resWith.addProperty("effectDuration", withEffectOut.getInt("EffectDuration"));
            ctx.recordReturn("MushroomCow.addAdditionalSaveData", resWith);
        } finally {
            cow.discard();
        }
    }
}
