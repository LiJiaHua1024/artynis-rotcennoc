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
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * Q0672: {@code net/minecraft/world/effect/MobEffectInstance#m_19545_} (loadSpecifiedEffect).
 *
 * <p>Covers {@code patches/net/minecraft/world/effect/MobEffectInstance.java.patch#7.1}:
 * calling {@code readCurativeItems(instance, tag)} on the loaded {@code MobEffectInstance}.
 */
public final class Q0672Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0672";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        int speedId = BuiltInRegistries.MOB_EFFECT.getId(MobEffects.MOVEMENT_SPEED);

        CompoundTag withCurative = new CompoundTag();
        withCurative.putByte("Id", (byte) speedId);
        withCurative.putInt("Duration", 100);
        withCurative.putByte("Amplifier", (byte) 0);
        ListTag list = new ListTag();
        list.add(new ItemStack(Items.APPLE).save(new CompoundTag()));
        withCurative.put("CurativeItems", list);

        CompoundTag withoutCurative = new CompoundTag();
        withoutCurative.putByte("Id", (byte) speedId);
        withoutCurative.putInt("Duration", 80);
        withoutCurative.putByte("Amplifier", (byte) 1);

        recordCase(ctx, "with_curative_items", MobEffectInstance.load(withCurative));
        recordCase(ctx, "without_curative_items", MobEffectInstance.load(withoutCurative));
    }

    private static void recordCase(ScenarioContext ctx, String caseName, MobEffectInstance inst) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("loaded", inst != null);
        JsonArray cures = new JsonArray();
        if (inst != null) {
            for (ItemStack s : inst.getCurativeItems()) {
                cures.add(BuiltInRegistries.ITEM.getKey(s.getItem()).toString());
            }
        }
        out.add("curativeItems", cures);
        ctx.recordReturn("MobEffectInstance.loadSpecifiedEffect", out);
    }
}
