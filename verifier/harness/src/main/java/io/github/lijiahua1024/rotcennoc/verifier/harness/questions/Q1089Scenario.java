package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.NbtJson;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.SuspiciousStewItem;

/**
 * Q1089: {@code net/minecraft/world/item/SuspiciousStewItem#m_43258_} (saveMobEffect).
 *
 * <p>Covers {@code SuspiciousStewItem.java.patch#1.1}:
 * {@code ForgeHooks.saveMobEffect(compoundtag1, "forge:effect_id", effect);}.
 */
public final class Q1089Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q1089";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ItemStack stew1 = new ItemStack(Items.SUSPICIOUS_STEW);
        SuspiciousStewItem.saveMobEffect(stew1, MobEffects.NIGHT_VISION, 120);
        recordStew(ctx, "night_vision", stew1);

        ItemStack stew2 = new ItemStack(Items.SUSPICIOUS_STEW);
        SuspiciousStewItem.saveMobEffect(stew2, MobEffects.POISON, 60);
        SuspiciousStewItem.saveMobEffect(stew2, MobEffects.JUMP, 80);
        recordStew(ctx, "multiple_effects", stew2);
    }

    private static void recordStew(ScenarioContext ctx, String caseName, ItemStack stew) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.add("stack", NbtJson.itemStack(stew));
        ctx.recordReturn("SuspiciousStewItem.saveMobEffect", out);
    }
}
