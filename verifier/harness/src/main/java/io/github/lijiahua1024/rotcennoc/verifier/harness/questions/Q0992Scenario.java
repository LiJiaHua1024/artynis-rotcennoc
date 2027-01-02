package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.inventory.BeaconMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;

/**
 * Q0992: {@code net/minecraft/world/inventory/BeaconMenu#m_7648_} (quickMoveStack).
 *
 * <p>Covers {@code patches/net/minecraft/world/inventory/BeaconMenu.java.patch#1.1}:
 * allowing shift-click of stacks larger than 1 into the beacon payment slot.
 */
public final class Q0992Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0992";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q0992Player", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);
        try {
            runCase(ctx, player, "stack_of_5_inv", 1, new ItemStack(Items.IRON_INGOT, 5), ItemStack.EMPTY);
            runCase(ctx, player, "single_ingot_inv", 1, new ItemStack(Items.IRON_INGOT, 1), ItemStack.EMPTY);
            runCase(ctx, player, "occupied_payment_slot", 1, new ItemStack(Items.IRON_INGOT, 1), new ItemStack(Items.GOLD_INGOT, 1));
            runCase(ctx, player, "non_payment_inv", 1, new ItemStack(Items.STICK, 3), ItemStack.EMPTY);
            runCase(ctx, player, "non_payment_hotbar", 28, new ItemStack(Items.STICK, 3), ItemStack.EMPTY);
        } finally {
            player.getInventory().clearContent();
        }
    }

    private static void runCase(ScenarioContext ctx, ServerPlayer player, String caseName,
                                int sourceSlot, ItemStack stack, ItemStack beaconSlotStack) {
        player.getInventory().clearContent();
        BeaconMenu menu = new BeaconMenu(1, player.getInventory());
        menu.getSlot(0).set(beaconSlotStack);
        menu.getSlot(sourceSlot).set(stack);
        ItemStack ret = menu.quickMoveStack(player, sourceSlot);
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("returnEmpty", ret.isEmpty());
        out.addProperty("beaconCount", menu.getSlot(0).getItem().getCount());
        out.addProperty("beaconItem", menu.getSlot(0).getItem().getItem().toString());
        out.addProperty("sourceRemaining", menu.getSlot(sourceSlot).getItem().getCount());
        ctx.recordReturn("BeaconMenu.quickMoveStack", out);
    }
}
