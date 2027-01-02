package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;

/**
 * Q0594: {@code net/minecraft/server/level/ServerPlayerGameMode#useItem}.
 *
 * <p>Covers {@code ServerPlayerGameMode.java.patch#6.1}:
 * {@code InteractionResult cancelResult = ForgeHooks.onItemRightClick(player, hand); if (cancelResult != null) return cancelResult;}.
 */
public final class Q0594Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0594";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q0594Player", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);
        final String[] currentCase = new String[]{""};
        final boolean[] cancelEvent = new boolean[]{false};

        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((PlayerInteractEvent.RightClickItem event) -> {
                if (event.getEntity() != player) {
                    return;
                }
                if (cancelEvent[0]) {
                    event.setCancellationResult(InteractionResult.CONSUME);
                    event.setCanceled(true);
                }
                JsonObject ev = new JsonObject();
                ev.addProperty("case", currentCase[0]);
                ev.addProperty("hand", event.getHand().name());
                ev.addProperty("canceled", event.isCanceled());
                ev.addProperty("cancellationResult", event.getCancellationResult().name());
                ctx.recordEvent("RightClickItem", ev);
            });

            // Case 1: canceled -> returns CONSUME early and does not consume bone meal / snowball.
            currentCase[0] = "canceled_right_click";
            cancelEvent[0] = true;
            ItemStack cancelStack = new ItemStack(Items.SNOWBALL, 2);
            player.setItemInHand(InteractionHand.MAIN_HAND, cancelStack);
            InteractionResult cancelRes = player.gameMode.useItem(player, level, cancelStack, InteractionHand.MAIN_HAND);
            recordResult(ctx, currentCase[0], cancelRes, player.getMainHandItem().getCount());

            // Case 2: allowed -> onItemRightClick returns null, vanilla snowball use consumes 1.
            currentCase[0] = "allowed_right_click";
            cancelEvent[0] = false;
            ItemStack allowStack = new ItemStack(Items.SNOWBALL, 2);
            player.setItemInHand(InteractionHand.MAIN_HAND, allowStack);
            InteractionResult allowRes = player.gameMode.useItem(player, level, allowStack, InteractionHand.MAIN_HAND);
            recordResult(ctx, currentCase[0], allowRes, player.getMainHandItem().getCount());
        } finally {
            player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
        }
    }

    private static void recordResult(ScenarioContext ctx, String caseName, InteractionResult result, int countAfter) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("result", result.name());
        out.addProperty("countAfter", countAfter);
        ctx.recordReturn("ServerPlayerGameMode.useItem", out);
    }
}
