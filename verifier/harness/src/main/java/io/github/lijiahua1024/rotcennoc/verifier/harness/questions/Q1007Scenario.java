package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.NbtJson;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.inventory.CraftingContainer;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.inventory.ResultSlot;
import net.minecraft.world.inventory.TransientCraftingContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraftforge.event.entity.player.PlayerEvent;

/**
 * Q1007: {@code net/minecraft/world/inventory/ResultSlot#m_5845_} (checkTakeAchievements).
 *
 * <p>Covers {@code patches/net/minecraft/world/inventory/ResultSlot.java.patch#1.1}:
 * fires {@link PlayerEvent.ItemCraftedEvent} when {@code removeCount > 0}.
 */
public final class Q1007Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q1007";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q1007Player", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);
        CraftingMenu menu = new CraftingMenu(0, player.getInventory());
        CraftingContainer craftSlots = new TransientCraftingContainer(menu, 2, 2);
        craftSlots.setItem(0, new ItemStack(Items.OAK_LOG, 1));
        SimpleContainer resultContainer = new SimpleContainer(1);
        TestableResultSlot resultSlot = new TestableResultSlot(player, craftSlots, resultContainer, 0, 0, 0);

        final String[] currentCase = new String[]{""};
        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((PlayerEvent.ItemCraftedEvent event) -> {
                if (event.getEntity() != player) {
                    return;
                }
                JsonObject data = new JsonObject();
                data.addProperty("case", currentCase[0]);
                data.add("crafting", NbtJson.itemStack(event.getCrafting()));
                data.addProperty("hasMatrix", event.getInventory() == craftSlots);
                ctx.recordEvent("PlayerEvent.ItemCraftedEvent", data);
            });

            // Case 1: removeCount > 0 -> Forge fires ItemCraftedEvent, reverted vanilla skips it.
            currentCase[0] = "take_positive_count";
            ItemStack planks = new ItemStack(Items.OAK_PLANKS, 4);
            resultSlot.callOnQuickCraft(planks, 4);
            resultSlot.onTake(player, planks);
            recordMarker(ctx, currentCase[0]);

            // Case 2: removeCount == 0 -> no ItemCraftedEvent.
            currentCase[0] = "take_zero_count";
            ItemStack zeroTake = new ItemStack(Items.STICK, 1);
            resultSlot.onTake(player, zeroTake);
            recordMarker(ctx, currentCase[0]);
        }
    }

    private static final class TestableResultSlot extends ResultSlot {
        TestableResultSlot(ServerPlayer player, CraftingContainer craftSlots, SimpleContainer container,
                           int slot, int x, int y) {
            super(player, craftSlots, container, slot, x, y);
        }

        void callOnQuickCraft(ItemStack stack, int amount) {
            this.onQuickCraft(stack, amount);
        }
    }

    private static void recordMarker(ScenarioContext ctx, String caseName) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("done", true);
        ctx.recordReturn("ResultSlot.checkTakeAchievements", out);
    }
}
