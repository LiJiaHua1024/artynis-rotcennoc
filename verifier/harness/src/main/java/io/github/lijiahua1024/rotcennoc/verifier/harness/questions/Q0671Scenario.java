package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectCategory;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;

/**
 * Q0671: {@code net/minecraft/world/effect/MobEffectInstance#m_19544_} (getEffect).
 *
 * <p>Covers {@code patches/net/minecraft/world/effect/MobEffectInstance.java.patch#3.1}:
 * {@code return this.effect == null ? null : ForgeRegistries.MOB_EFFECTS.getDelegateOrThrow(this.effect).get();}.
 */
public final class Q0671Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0671";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        // Branch 1: effect == null -> returns null cleanly.
        MobEffectInstance nullInst = new MobEffectInstance((MobEffect) null);
        record(ctx, "null_effect", nullInst.getEffect() == null ? "null" : "nonnull");

        // Branch 2: registered effect -> returns delegate value.
        MobEffectInstance regInst = new MobEffectInstance(MobEffects.MOVEMENT_SPEED, 100);
        record(ctx, "registered_speed", regInst.getEffect() == MobEffects.MOVEMENT_SPEED ? "match" : "mismatch");

        // Branch 3: unregistered effect -> Forge throws from getDelegateOrThrow; vanilla returns raw instance.
        MobEffect unregistered = new MobEffect(MobEffectCategory.NEUTRAL, 0x123456) {
        };
        MobEffectInstance unregInst = new MobEffectInstance(unregistered, 100);
        String outcome;
        try {
            MobEffect got = unregInst.getEffect();
            outcome = got == unregistered ? "returned_raw" : "returned_other";
        } catch (RuntimeException e) {
            outcome = "exception:" + e.getClass().getSimpleName();
        }
        record(ctx, "unregistered_effect", outcome);
    }

    private static void record(ScenarioContext ctx, String caseName, String outcome) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("outcome", outcome);
        ctx.recordReturn("MobEffectInstance.getEffect", out);
    }
}
