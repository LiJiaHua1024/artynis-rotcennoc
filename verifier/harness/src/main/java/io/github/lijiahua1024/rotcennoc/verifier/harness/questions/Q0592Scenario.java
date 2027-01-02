package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.level.GameType;
import net.minecraftforge.event.entity.player.PlayerContainerEvent;

import java.util.OptionalInt;

/**
 * Q0592: {@code net/minecraft/server/level/ServerPlayer#doCloseContainer}.
 *
 * <p>Covers {@code ServerPlayer.java.patch#11.1}: posting
 * {@link PlayerContainerEvent.Close} before restoring {@code containerMenu = inventoryMenu}.
 */
public final class Q0592Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0592";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q0592Player", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);

        final String[] currentCase = new String[]{""};
        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((PlayerContainerEvent.Close event) -> {
                if (event.getEntity() != player) {
                    return;
                }
                JsonObject data = new JsonObject();
                data.addProperty("case", currentCase[0]);
                data.addProperty("containerId", event.getContainer().containerId);
                data.addProperty("isInventoryMenu", event.getContainer() == player.inventoryMenu);
                data.addProperty("isChestMenu", event.getContainer() instanceof ChestMenu);
                ctx.recordEvent("PlayerContainerEvent.Close", data);
            });

            // Case 1: Close an opened chest menu -> event receives the chest menu, then switches to inventoryMenu.
            currentCase[0] = "close_chest_menu";
            OptionalInt opened = player.openMenu(new SimpleMenuProvider(
                    (id, inv, p) -> ChestMenu.threeRows(id, inv, new SimpleContainer(27)),
                    Component.literal("q0592_chest")));
            int menuIdBefore = player.containerMenu.containerId;
            boolean wasChestMenu = player.containerMenu != player.inventoryMenu;
            player.doCloseContainer();
            JsonObject chestOut = new JsonObject();
            chestOut.addProperty("case", currentCase[0]);
            chestOut.addProperty("openedPresent", opened.isPresent());
            chestOut.addProperty("menuIdBefore", menuIdBefore);
            chestOut.addProperty("wasChestMenu", wasChestMenu);
            chestOut.addProperty("afterIsInventoryMenu", player.containerMenu == player.inventoryMenu);
            ctx.recordReturn("ServerPlayer.doCloseContainer", chestOut);

            // Case 2: Close when already on inventoryMenu -> event still fires with inventoryMenu.
            currentCase[0] = "close_inventory_menu";
            player.doCloseContainer();
            JsonObject invOut = new JsonObject();
            invOut.addProperty("case", currentCase[0]);
            invOut.addProperty("afterIsInventoryMenu", player.containerMenu == player.inventoryMenu);
            ctx.recordReturn("ServerPlayer.doCloseContainer", invOut);
        } finally {
            player.containerMenu = player.inventoryMenu;
        }
    }
}
