package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.NbtJson;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.List;

/**
 * Q0676: {@code net/minecraft/world/effect/MobEffectInstance#m_19567_} (writeDetailsTo).
 *
 * <p>Covers {@code patches/net/minecraft/world/effect/MobEffectInstance.java.patch#5.1}:
 * calling {@code writeCurativeItems(nbt)}.
 */
public final class Q0676Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0676";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        MobEffectInstance customCurative = new MobEffectInstance(MobEffects.POISON, 100);
        customCurative.setCurativeItems(List.of(new ItemStack(Items.GOLDEN_APPLE)));
        CompoundTag customTag = customCurative.save(new CompoundTag());
        record(ctx, "custom_curative", customTag);

        MobEffectInstance emptyCurative = new MobEffectInstance(MobEffects.POISON, 100);
        emptyCurative.setCurativeItems(List.of());
        CompoundTag emptyTag = emptyCurative.save(new CompoundTag());
        record(ctx, "empty_curative", emptyTag);

        MobEffectInstance defaultCurative = new MobEffectInstance(MobEffects.POISON, 100);
        CompoundTag defaultTag = defaultCurative.save(new CompoundTag());
        record(ctx, "default_curative", defaultTag);
    }

    private static void record(ScenarioContext ctx, String caseName, CompoundTag tag) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("hasCurativeItems", tag.contains("CurativeItems"));
        out.add("nbt", NbtJson.toJson(tag));
        ctx.recordReturn("MobEffectInstance.writeDetailsTo", out);
    }
}
