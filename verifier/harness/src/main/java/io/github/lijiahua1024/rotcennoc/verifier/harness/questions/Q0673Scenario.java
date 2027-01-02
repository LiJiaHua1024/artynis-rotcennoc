package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.List;

/**
 * Q0673: {@code net/minecraft/world/effect/MobEffectInstance#m_19548_} (setDetailsFrom).
 *
 * <p>Covers {@code MobEffectInstance.java.patch#2.1}: copying {@code curativeItems}
 * (preserving {@code null} when uninitialized, copying list otherwise).
 */
public final class Q0673Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0673";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        // Case 1: Non-null curativeItems copied from src to dst (amplifier 1 > 0 triggers setDetailsFrom).
        MobEffectInstance srcCustom = new MobEffectInstance(MobEffects.MOVEMENT_SPEED, 200, 1);
        srcCustom.setCurativeItems(List.of(new ItemStack(Items.APPLE), new ItemStack(Items.GOLDEN_CARROT)));
        MobEffectInstance dst1 = new MobEffectInstance(MobEffects.MOVEMENT_SPEED, 100, 0);
        dst1.setCurativeItems(List.of(new ItemStack(Items.BREAD)));
        dst1.update(srcCustom);
        recordCuratives(ctx, "copy_custom_curative_items", dst1);

        // Case 2: Null curativeItems on src resets dst's curativeItems to null (lazy default milk bucket).
        MobEffectInstance srcNull = new MobEffectInstance(MobEffects.MOVEMENT_SPEED, 200, 1);
        MobEffectInstance dst2 = new MobEffectInstance(MobEffects.MOVEMENT_SPEED, 100, 0);
        dst2.setCurativeItems(List.of(new ItemStack(Items.BREAD)));
        dst2.update(srcNull);
        recordCuratives(ctx, "copy_null_curative_items", dst2);
    }

    private static void recordCuratives(ScenarioContext ctx, String caseName, MobEffectInstance effect) {
        JsonArray arr = new JsonArray();
        for (ItemStack s : effect.getCurativeItems()) {
            arr.add(BuiltInRegistries.ITEM.getKey(s.getItem()).toString());
        }
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.add("curativeItems", arr);
        ctx.recordReturn("MobEffectInstance.setDetailsFrom", out);
    }
}
