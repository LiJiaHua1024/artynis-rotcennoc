package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestCounterCapability;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * Q1055: {@code net/minecraft/world/item/ItemStack#isSameItemSameTags(ItemStack, ItemStack)}.
 *
 * <p>Covers {@code ItemStack.java.patch#13.1}: checking {@code stackA.areCapsCompatible(stackB)}
 * alongside item and tag equality.
 */
public final class Q1055Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q1055";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ItemStack capZero = new ItemStack(TestMod.TEST_CAP_ITEM.get());
        ItemStack capZeroCopy = new ItemStack(TestMod.TEST_CAP_ITEM.get());
        ItemStack capSeven = new ItemStack(TestMod.TEST_CAP_ITEM.get());
        capSeven.getCapability(TestCounterCapability.CAPABILITY).ifPresent(c -> c.setValue(7));

        ItemStack nbtA = new ItemStack(Items.STICK);
        nbtA.getOrCreateTag().putString("k", "a");
        ItemStack nbtB = new ItemStack(Items.STICK);
        nbtB.getOrCreateTag().putString("k", "b");

        recordCompare(ctx, "same_item_diff_cap", capZero, capSeven);
        recordCompare(ctx, "same_item_same_cap", capZero, capZeroCopy);
        recordCompare(ctx, "same_item_diff_nbt", nbtA, nbtB);
        recordCompare(ctx, "diff_items", new ItemStack(Items.STICK), new ItemStack(Items.APPLE));
        recordCompare(ctx, "both_empty", ItemStack.EMPTY, ItemStack.EMPTY);
        recordCompare(ctx, "one_empty", ItemStack.EMPTY, new ItemStack(Items.STICK));
    }

    private static void recordCompare(ScenarioContext ctx, String caseName, ItemStack a, ItemStack b) {
        boolean same = ItemStack.isSameItemSameTags(a, b);
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("same", same);
        ctx.recordReturn("ItemStack.isSameItemSameTags", out);
    }
}
