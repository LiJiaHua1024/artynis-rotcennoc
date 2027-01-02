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
import net.minecraft.world.inventory.FurnaceResultSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraftforge.event.entity.player.PlayerEvent;

/**
 * Q1000: {@code net/minecraft/world/inventory/FurnaceResultSlot#m_5845_} (checkTakeAchievements).
 *
 * <p>Covers {@code patches/net/minecraft/world/inventory/FurnaceResultSlot.java.patch#1.1}:
 * fires {@link PlayerEvent.ItemSmeltedEvent}.
 */
public final class Q1000Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q1000";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q1000Player", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);
        TestableFurnaceResultSlot slot = new TestableFurnaceResultSlot(player, new SimpleContainer(3), 2, 0, 0);

        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((PlayerEvent.ItemSmeltedEvent event) -> {
                if (event.getEntity() != player) {
                    return;
                }
                JsonObject data = new JsonObject();
                data.add("smelting", NbtJson.itemStack(event.getSmelting()));
                data.addProperty("player", event.getEntity().getGameProfile().getName());
                ctx.recordEvent("PlayerEvent.ItemSmeltedEvent", data);
            });

            ItemStack ingot = new ItemStack(Items.IRON_INGOT, 1);
            slot.callOnQuickCraft(ingot, 1);
            slot.onTake(player, ingot);

            JsonObject marker = new JsonObject();
            marker.addProperty("done", true);
            ctx.recordReturn("FurnaceResultSlot.checkTakeAchievements", marker);
        }
    }

    private static final class TestableFurnaceResultSlot extends FurnaceResultSlot {
        TestableFurnaceResultSlot(ServerPlayer player, SimpleContainer container, int slot, int x, int y) {
            super(player, container, slot, x, y);
        }

        void callOnQuickCraft(ItemStack stack, int amount) {
            this.onQuickCraft(stack, amount);
        }
    }
}
