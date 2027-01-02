package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * Q1065: {@code net/minecraft/world/item/ItemStack#m_41741_} (getMaxStackSize).
 *
 * <p>Covers {@code ItemStack.java.patch#7.2}: delegating {@code getMaxStackSize()} to the
 * stack-sensitive {@code IForgeItem#getMaxStackSize(ItemStack)} method instead of
 * {@code Item#getMaxStackSize()}.
 */
public final class Q1065Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q1065";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        recordSize(ctx, "custom_count_1", new ItemStack(TestMod.TEST_T27_STACK_ITEM.get(), 1));
        recordSize(ctx, "custom_count_16", new ItemStack(TestMod.TEST_T27_STACK_ITEM.get(), 16));
        recordSize(ctx, "vanilla_apple", new ItemStack(Items.APPLE, 1));
        recordSize(ctx, "vanilla_ender_pearl", new ItemStack(Items.ENDER_PEARL, 1));
    }

    private static void recordSize(ScenarioContext ctx, String caseName, ItemStack stack) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("count", stack.getCount());
        out.addProperty("maxStackSize", stack.getMaxStackSize());
        ctx.recordReturn("ItemStack.getMaxStackSize", out);
    }
}
