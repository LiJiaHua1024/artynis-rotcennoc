package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.SuspiciousStewItem;

/**
 * Q1088: {@code net/minecraft/world/item/SuspiciousStewItem#m_258054_} (listPotionEffects).
 *
 * <p>Covers {@code patches/net/minecraft/world/item/SuspiciousStewItem.java.patch#2.1}:
 * calling {@code ForgeHooks.loadMobEffect(tag, "forge:effect_id", effect)}.
 */
public final class Q1088Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q1088";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ItemStack stack = new ItemStack(Items.SUSPICIOUS_STEW);
        ListTag effects = new ListTag();

        CompoundTag forgeEntry = new CompoundTag();
        forgeEntry.putInt("EffectId", 0);
        forgeEntry.putString("forge:effect_id", "minecraft:speed");
        forgeEntry.putInt("EffectDuration", 40);
        effects.add(forgeEntry);

        CompoundTag vanillaEntry = new CompoundTag();
        vanillaEntry.putInt("EffectId", 1);
        vanillaEntry.putInt("EffectDuration", 60);
        effects.add(vanillaEntry);

        CompoundTag unknownEntry = new CompoundTag();
        unknownEntry.putInt("EffectId", 0);
        unknownEntry.putInt("EffectDuration", 20);
        effects.add(unknownEntry);

        stack.getOrCreateTag().put("Effects", effects);

        JsonArray collected = new JsonArray();
        SuspiciousStewItem.listPotionEffects(stack, inst -> {
            JsonObject obj = new JsonObject();
            obj.addProperty("effect", BuiltInRegistries.MOB_EFFECT.getKey(inst.getEffect()).toString());
            obj.addProperty("duration", inst.getDuration());
            collected.add(obj);
        });

        JsonObject out = new JsonObject();
        out.add("effects", collected);
        ctx.recordReturn("SuspiciousStewItem.listPotionEffects", out);
    }
}
