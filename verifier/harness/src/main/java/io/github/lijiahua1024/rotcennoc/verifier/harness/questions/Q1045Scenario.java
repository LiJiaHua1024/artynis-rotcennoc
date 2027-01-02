package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * Q1045: {@code net/minecraft/world/item/Item#m_41463_} (useOnRelease).
 *
 * <p>Covers {@code patches/net/minecraft/world/item/Item.java.patch#11.3}:
 * {@code return stack.getItem() == Items.CROSSBOW;} instead of {@code return false;}.
 */
public final class Q1045Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q1045";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        record(ctx, "crossbow_stack_on_stick_item", Items.STICK.useOnRelease(new ItemStack(Items.CROSSBOW)));
        record(ctx, "crossbow_stack_on_crossbow_item", Items.CROSSBOW.useOnRelease(new ItemStack(Items.CROSSBOW)));
        record(ctx, "stick_stack_on_stick_item", Items.STICK.useOnRelease(new ItemStack(Items.STICK)));
    }

    private static void record(ScenarioContext ctx, String caseName, boolean result) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("useOnRelease", result);
        ctx.recordReturn("Item.useOnRelease", out);
    }
}
