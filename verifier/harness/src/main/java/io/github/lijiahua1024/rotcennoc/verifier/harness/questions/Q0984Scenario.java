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
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraftforge.event.ItemStackedOnOtherEvent;

/**
 * Q0984: {@code net/minecraft/world/inventory/AbstractContainerMenu#m_150430_} (doClick).
 *
 * <p>Covers {@code patches/net/minecraft/world/inventory/AbstractContainerMenu.java.patch#3.1}:
 * {@code if (!ForgeHooks.onItemStackedOn(itemstack9, itemstack10, slot7, clickaction, player, createCarriedSlotAccess()))}.
 */
public final class Q0984Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0984";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q0984Player", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);

        final String[] currentCase = new String[]{""};
        final boolean[] cancelEvent = new boolean[]{false};
        final boolean[] eventFired = new boolean[]{false};

        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((ItemStackedOnOtherEvent event) -> {
                if (event.getPlayer() != player) {
                    return;
                }
                eventFired[0] = true;
                if (cancelEvent[0]) {
                    event.setCanceled(true);
                }
                JsonObject ev = new JsonObject();
                ev.addProperty("case", currentCase[0]);
                ev.addProperty("clickAction", event.getClickAction().name());
                ev.addProperty("canceled", event.isCanceled());
                ev.add("stackedOn", NbtJson.itemStack(event.getStackedOnItem()));
                ev.add("carried", NbtJson.itemStack(event.getCarriedItem()));
                ctx.recordEvent("ItemStackedOnOtherEvent", ev);
            });

            runCase(player, "pickup_canceled", new ItemStack(Items.DIRT, 1),
                    new ItemStack(Items.STONE, 1), true, currentCase, cancelEvent, eventFired, ctx);
            runCase(player, "pickup_allowed", new ItemStack(Items.DIRT, 1),
                    new ItemStack(Items.STONE, 1), false, currentCase, cancelEvent, eventFired, ctx);
            runCase(player, "empty_slot_allowed", ItemStack.EMPTY,
                    new ItemStack(Items.DIRT, 1), false, currentCase, cancelEvent, eventFired, ctx);
        } finally {
            player.getInventory().clearContent();
        }
    }

    private static void runCase(ServerPlayer player, String caseName, ItemStack slotInitial,
                                ItemStack carriedInitial, boolean cancel, String[] currentCase,
                                boolean[] cancelEvent, boolean[] eventFired, ScenarioContext ctx) {
        currentCase[0] = caseName;
        cancelEvent[0] = cancel;
        eventFired[0] = false;

        SimpleContainer container = new SimpleContainer(9);
        container.setItem(0, slotInitial);
        ChestMenu menu = new ChestMenu(MenuType.GENERIC_9x1, 0, player.getInventory(), container, 1);
        menu.setCarried(carriedInitial);

        try {
            menu.clicked(0, 0, ClickType.PICKUP, player);
            JsonObject out = new JsonObject();
            out.addProperty("case", caseName);
            out.addProperty("eventFired", eventFired[0]);
            out.add("slotAfter", NbtJson.itemStack(menu.getSlot(0).getItem()));
            out.add("carriedAfter", NbtJson.itemStack(menu.getCarried()));
            ctx.recordReturn("AbstractContainerMenu.doClick", out);
        } finally {
            menu.setCarried(ItemStack.EMPTY);
        }
    }
}
