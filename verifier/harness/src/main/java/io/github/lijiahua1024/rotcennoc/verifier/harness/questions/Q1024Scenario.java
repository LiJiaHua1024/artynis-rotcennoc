package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.inventory.ClickAction;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;

/**
 * Q1024: {@code net/minecraft/world/item/BundleItem#m_142207_} (overrideStackedOnOther).
 *
 * <p>Covers {@code patches/net/minecraft/world/item/BundleItem.java.patch#1.1}:
 * rejecting stacked bundles ({@code stack.getCount() != 1}).
 */
public final class Q1024Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q1024";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q1024Player", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);
        try {
            runCase(ctx, player, "stacked_bundle_secondary", 2, ClickAction.SECONDARY);
            runCase(ctx, player, "single_bundle_secondary", 1, ClickAction.SECONDARY);
            runCase(ctx, player, "single_bundle_primary", 1, ClickAction.PRIMARY);
        } finally {
            player.discard();
        }
    }

    private static void runCase(ScenarioContext ctx, ServerPlayer player,
                                String caseName, int bundleCount, ClickAction action) {
        ItemStack bundle = new ItemStack(Items.BUNDLE, bundleCount);
        SimpleContainer container = new SimpleContainer(1);
        container.setItem(0, new ItemStack(Items.APPLE, 1));
        Slot slot = new Slot(container, 0, 0, 0);

        boolean handled = Items.BUNDLE.overrideStackedOnOther(bundle, slot, action, player);
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("handled", handled);
        out.addProperty("slotRemainingCount", slot.getItem().getCount());
        ctx.recordReturn("BundleItem.overrideStackedOnOther", out);
    }
}
