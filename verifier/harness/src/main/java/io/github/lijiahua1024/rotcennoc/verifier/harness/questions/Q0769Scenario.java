package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.entity.monster.Creeper;

/**
 * Question Q0769:
 * {@code net/minecraft/world/entity/Mob}: {@code finalizeSpawn} (#8.1),
 * {@code addAdditionalSaveData} (#3.1), and {@code readAdditionalSaveData} (#4.1)
 * sharing Forge's {@code spawnType} field.
 */
public final class Q0769Scenario implements QuestionScenario {
    private static final String SPAWN_TYPE_KEY = "forge:spawn_type";

    @Override
    public String questionId() {
        return "Q0769";
    }

    @SuppressWarnings("deprecation")
    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        // Case 1 (#3.1 notTaken): fresh mob has null spawnType -> addAdditionalSaveData omits key.
        Creeper fresh = new Creeper(EntityType.CREEPER, level);
        CompoundTag freshTag = new CompoundTag();
        fresh.addAdditionalSaveData(freshTag);
        recordState(ctx, "fresh_null_save", fresh.getSpawnType(), freshTag);

        // Case 2 (#8.1 + #3.1 taken): finalizeSpawn sets spawnType; addAdditionalSaveData writes it.
        Creeper finalized = new Creeper(EntityType.CREEPER, level);
        finalized.finalizeSpawn(level, level.getCurrentDifficultyAt(QuestionArena.ORIGIN),
                MobSpawnType.SPAWNER, null, null);
        CompoundTag finalizedTag = new CompoundTag();
        finalized.addAdditionalSaveData(finalizedTag);
        recordState(ctx, "finalized_spawner_save", finalized.getSpawnType(), finalizedTag);

        // Case 3 (#4.1 contains == false): readAdditionalSaveData without key leaves spawnType null.
        Creeper readEmpty = new Creeper(EntityType.CREEPER, level);
        CompoundTag emptyTag = new CompoundTag();
        readEmpty.readAdditionalSaveData(emptyTag);
        recordState(ctx, "read_missing_key", readEmpty.getSpawnType(), emptyTag);

        // Case 4 (#4.1 contains == true, valid enum): restores spawnType from NBT.
        Creeper readValid = new Creeper(EntityType.CREEPER, level);
        CompoundTag validTag = new CompoundTag();
        validTag.putString(SPAWN_TYPE_KEY, MobSpawnType.COMMAND.name());
        readValid.readAdditionalSaveData(validTag);
        recordState(ctx, "read_valid_key", readValid.getSpawnType(), validTag);

        // Case 5 (#4.1 contains == true, invalid enum -> catch removes key): leaves spawnType null and removes tag.
        Creeper readInvalid = new Creeper(EntityType.CREEPER, level);
        CompoundTag invalidTag = new CompoundTag();
        invalidTag.putString(SPAWN_TYPE_KEY, "Q0769_INVALID_SPAWN_TYPE");
        readInvalid.readAdditionalSaveData(invalidTag);
        recordState(ctx, "read_invalid_key", readInvalid.getSpawnType(), invalidTag);
    }

    private static void recordState(ScenarioContext ctx, String caseName, MobSpawnType spawnType, CompoundTag tag) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        if (spawnType != null) {
            out.addProperty("spawnType", spawnType.name());
        } else {
            out.add("spawnType", JsonNull.INSTANCE);
        }
        out.addProperty("tagHasSpawnType", tag.contains(SPAWN_TYPE_KEY));
        if (tag.contains(SPAWN_TYPE_KEY)) {
            out.addProperty("tagSpawnTypeValue", tag.getString(SPAWN_TYPE_KEY));
        } else {
            out.add("tagSpawnTypeValue", JsonNull.INSTANCE);
        }
        ctx.recordReturn("Mob.spawnType", out);
    }
}
