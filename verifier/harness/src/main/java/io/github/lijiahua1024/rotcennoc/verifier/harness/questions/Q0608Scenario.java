package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraftforge.event.entity.living.LivingSwapItemsEvent;

/**
 * Q0608: {@code net/minecraft/server/network/ServerGamePacketListenerImpl#m_7502_} (handlePlayerAction).
 *
 * <p>Covers {@code patches/net/minecraft/server/network/ServerGamePacketListenerImpl.java.patch#2.1}:
 * firing {@code ForgeHooks.onLivingSwapHandItems}, respecting cancellation and modified items.
 */
public final class Q0608Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0608";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q0608Player", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);
        final String[] currentCase = new String[]{""};
        final boolean[] eventFired = new boolean[]{false};

        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((LivingSwapItemsEvent.Hands e) -> {
                if (e.getEntity() != player) {
                    return;
                }
                eventFired[0] = true;
                if ("override_items".equals(currentCase[0])) {
                    e.setItemSwappedToMainHand(new ItemStack(Items.DIAMOND));
                    e.setItemSwappedToOffHand(new ItemStack(Items.EMERALD));
                } else if ("cancel_swap".equals(currentCase[0])) {
                    e.setCanceled(true);
                }
            });

            runCase(player, "normal_swap", GameType.SURVIVAL, false, currentCase, eventFired, ctx);
            runCase(player, "override_items", GameType.SURVIVAL, false, currentCase, eventFired, ctx);
            runCase(player, "cancel_swap", GameType.SURVIVAL, true, currentCase, eventFired, ctx);
            runCase(player, "spectator_noop", GameType.SPECTATOR, false, currentCase, eventFired, ctx);
        } finally {
            player.stopUsingItem();
            player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            player.setItemInHand(InteractionHand.OFF_HAND, ItemStack.EMPTY);
        }
    }

    private static void runCase(ServerPlayer player, String caseName, GameType gameType, boolean startUsingShield,
                                String[] currentCase, boolean[] eventFired, ScenarioContext ctx) {
        currentCase[0] = caseName;
        eventFired[0] = false;
        player.stopUsingItem();
        player.gameMode.changeGameModeForPlayer(gameType);
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_SWORD));
        player.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.SHIELD));
        if (startUsingShield) {
            player.startUsingItem(InteractionHand.OFF_HAND);
        }

        ServerboundPlayerActionPacket pkt = new ServerboundPlayerActionPacket(
                ServerboundPlayerActionPacket.Action.SWAP_ITEM_WITH_OFFHAND, BlockPos.ZERO, Direction.DOWN);
        player.connection.handlePlayerAction(pkt);

        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("eventFired", eventFired[0]);
        out.addProperty("mainHand", BuiltInRegistries.ITEM.getKey(player.getMainHandItem().getItem()).toString());
        out.addProperty("offHand", BuiltInRegistries.ITEM.getKey(player.getOffhandItem().getItem()).toString());
        out.addProperty("stillUsing", player.isUsingItem());
        ctx.recordReturn("ServerGamePacketListenerImpl.handlePlayerAction", out);
        player.stopUsingItem();
    }
}
