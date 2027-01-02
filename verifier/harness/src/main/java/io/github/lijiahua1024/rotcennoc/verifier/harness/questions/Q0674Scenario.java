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

/**
 * Q0674: {@code net/minecraft/world/effect/MobEffectInstance#save(CompoundTag)}.
 *
 * <p>Covers {@code MobEffectInstance.java.patch#4.1}: calling
 * {@code ForgeHooks.saveMobEffect(tag, "forge:id", this.getEffect())}.
 */
public final class Q0674Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0674";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        recordSaved(ctx, "speed", new MobEffectInstance(MobEffects.MOVEMENT_SPEED, 120, 1));
        recordSaved(ctx, "poison", new MobEffectInstance(MobEffects.POISON, 60, 0, true, false));
    }

    private static void recordSaved(ScenarioContext ctx, String caseName, MobEffectInstance instance) {
        CompoundTag saved = instance.save(new CompoundTag());
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("hasForgeId", saved.contains("forge:id"));
        out.addProperty("forgeId", saved.getString("forge:id"));
        out.add("nbt", NbtJson.toJson(saved));
        ctx.recordReturn("MobEffectInstance.save", out);
    }
}
