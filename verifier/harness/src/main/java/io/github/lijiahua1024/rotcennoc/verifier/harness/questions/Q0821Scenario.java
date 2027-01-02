package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.NbtJson;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.MushroomCow;

/**
 * Q0821: {@code net/minecraft/world/entity/animal/MushroomCow#readAdditionalSaveData}.
 *
 * <p>Covers {@code MushroomCow.java.patch#6.1}: loading {@code forge:effect_id} via
 * {@code ForgeHooks.loadMobEffect(tag, "forge:effect_id", this.effect)}.
 */
public final class Q0821Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0821";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        MushroomCow cow = EntityType.MOOSHROOM.create(level);
        if (cow == null) {
            throw new IllegalStateException("Failed to create mooshroom for Q0821");
        }
        try {
            // Case 1: invalid numeric EffectId + valid forge:effect_id -> Forge recovers night_vision.
            CompoundTag forgeTag = new CompoundTag();
            forgeTag.putString("Type", "red");
            forgeTag.putByte("EffectId", (byte) 0);
            forgeTag.putString("forge:effect_id", "minecraft:night_vision");
            forgeTag.putInt("EffectDuration", 200);
            cow.readAdditionalSaveData(forgeTag);
            CompoundTag savedForge = new CompoundTag();
            cow.addAdditionalSaveData(savedForge);
            JsonObject fOut = new JsonObject();
            fOut.addProperty("case", "forge_effect_id_override");
            fOut.addProperty("savedEffectId", savedForge.getString("forge:effect_id"));
            fOut.add("nbt", NbtJson.toJson(savedForge));
            ctx.recordReturn("MushroomCow.readAdditionalSaveData", fOut);

            // Case 2: vanilla numeric EffectId (speed = 1) with no forge:effect_id.
            CompoundTag vanillaTag = new CompoundTag();
            vanillaTag.putString("Type", "brown");
            vanillaTag.putByte("EffectId", (byte) 1);
            vanillaTag.putInt("EffectDuration", 120);
            cow.readAdditionalSaveData(vanillaTag);
            CompoundTag savedVanilla = new CompoundTag();
            cow.addAdditionalSaveData(savedVanilla);
            JsonObject vOut = new JsonObject();
            vOut.addProperty("case", "vanilla_numeric_effect_id");
            vOut.addProperty("savedEffectId", savedVanilla.getString("forge:effect_id"));
            vOut.add("nbt", NbtJson.toJson(savedVanilla));
            ctx.recordReturn("MushroomCow.readAdditionalSaveData", vOut);
        } finally {
            cow.discard();
        }
    }
}
