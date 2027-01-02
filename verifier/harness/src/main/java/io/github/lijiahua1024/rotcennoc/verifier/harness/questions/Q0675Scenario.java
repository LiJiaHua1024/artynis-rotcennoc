package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.effect.MobEffectInstance;

/**
 * Q0675: {@code net/minecraft/world/effect/MobEffectInstance#m_19560_} (load).
 *
 * <p>Covers both Forge edits in {@code patches/net/minecraft/world/effect/MobEffectInstance.java.patch}:
 * <ul>
 *   <li>#6.1: reads {@code tag.getByte("Id") & 0xFF} instead of {@code tag.getInt("Id")}</li>
 *   <li>#6.2: resolves {@code "forge:id"} via {@code ForgeHooks.loadMobEffect}</li>
 * </ul>
 */
public final class Q0675Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0675";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        // Case 1 (#6.1): IntTag Id=257 -> getByte()&0xFF yields 1 (speed); reverted getInt() yields 257 (null).
        CompoundTag maskedIdTag = new CompoundTag();
        maskedIdTag.putInt("Id", 257);
        maskedIdTag.putInt("Duration", 100);
        record(ctx, "masked_byte_id_257", MobEffectInstance.load(maskedIdTag));

        // Case 2 (#6.2): forge:id overrides numeric Id=1 (speed) -> regeneration.
        CompoundTag forgeIdTag = new CompoundTag();
        forgeIdTag.putByte("Id", (byte) 1);
        forgeIdTag.putString("forge:id", "minecraft:regeneration");
        forgeIdTag.putInt("Duration", 120);
        record(ctx, "forge_id_override", MobEffectInstance.load(forgeIdTag));

        // Case 3: normal numeric byte Id=1 -> speed.
        CompoundTag normalTag = new CompoundTag();
        normalTag.putByte("Id", (byte) 1);
        normalTag.putInt("Duration", 60);
        record(ctx, "normal_byte_id_1", MobEffectInstance.load(normalTag));

        // Case 4: unknown byte Id=250 with no forge:id -> null.
        CompoundTag unknownTag = new CompoundTag();
        unknownTag.putByte("Id", (byte) 250);
        unknownTag.putInt("Duration", 60);
        record(ctx, "unknown_id_null", MobEffectInstance.load(unknownTag));
    }

    private static void record(ScenarioContext ctx, String caseName, MobEffectInstance inst) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("isNull", inst == null);
        if (inst != null) {
            out.addProperty("effect", BuiltInRegistries.MOB_EFFECT.getKey(inst.getEffect()).toString());
            out.addProperty("duration", inst.getDuration());
        }
        ctx.recordReturn("MobEffectInstance.load", out);
    }
}
