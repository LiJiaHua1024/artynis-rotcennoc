package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.trading.MerchantOffer;

/**
 * Q1140: {@code net/minecraft/world/item/trading/MerchantOffer#m_45358_} (getCostA).
 *
 * <p>Covers {@code patches/net/minecraft/world/item/trading/MerchantOffer.java.patch#1.1}:
 * clamping cost count with {@code this.baseCostA.getMaxStackSize()} instead of
 * {@code this.baseCostA.getItem().getMaxStackSize()}.
 */
public final class Q1140Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q1140";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        // TestStackSizeItem returns max stack size 16 when count >= 16, 32 when count < 16; item default is 32.
        MerchantOffer clampedOffer = new MerchantOffer(
                new ItemStack(TestMod.TEST_T27_STACK_ITEM.get(), 20),
                new ItemStack(Items.APPLE, 1),
                10, 0, 0.0f);
        clampedOffer.setSpecialPriceDiff(10);
        recordCost(ctx, "stack_sensitive_clamp_16", clampedOffer.getCostA());

        MerchantOffer belowThresholdOffer = new MerchantOffer(
                new ItemStack(TestMod.TEST_T27_STACK_ITEM.get(), 10),
                new ItemStack(Items.APPLE, 1),
                10, 0, 0.0f);
        belowThresholdOffer.setSpecialPriceDiff(5);
        recordCost(ctx, "stack_sensitive_below_threshold", belowThresholdOffer.getCostA());

        MerchantOffer emptyOffer = new MerchantOffer(ItemStack.EMPTY, new ItemStack(Items.APPLE, 1), 10, 0, 0.0f);
        recordCost(ctx, "empty_cost", emptyOffer.getCostA());

        MerchantOffer vanillaOffer = new MerchantOffer(
                new ItemStack(Items.EMERALD, 10), new ItemStack(Items.APPLE, 1), 10, 0, 0.0f);
        vanillaOffer.setSpecialPriceDiff(2);
        recordCost(ctx, "vanilla_emerald", vanillaOffer.getCostA());
    }

    private static void recordCost(ScenarioContext ctx, String caseName, ItemStack cost) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("empty", cost.isEmpty());
        out.addProperty("count", cost.getCount());
        ctx.recordReturn("MerchantOffer.getCostA", out);
    }
}
