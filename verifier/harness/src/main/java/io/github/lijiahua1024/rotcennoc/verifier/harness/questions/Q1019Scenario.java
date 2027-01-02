package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraftforge.event.entity.player.ArrowNockEvent;

/**
 * Q1019: {@code net/minecraft/world/item/BowItem#m_7203_} (use).
 *
 * <p>Covers {@code patches/net/minecraft/world/item/BowItem.java.patch#2.1}:
 * {@code InteractionResultHolder<ItemStack> ret = ForgeEventFactory.onArrowNock(...); if (ret != null) return ret;}.
 */
public final class Q1019Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q1019";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q1019Player", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);

        final String[] currentCase = new String[]{""};
        final boolean[] overrideSuccess = new boolean[]{false};
        final boolean[] overrideFail = new boolean[]{false};
        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((ArrowNockEvent event) -> {
                if (event.getEntity() != player || currentCase[0].isEmpty()) {
                    return;
                }
                if (overrideSuccess[0]) {
                    event.setAction(InteractionResultHolder.success(event.getBow()));
                } else if (overrideFail[0]) {
                    event.setAction(InteractionResultHolder.fail(event.getBow()));
                }
                JsonObject ev = new JsonObject();
                ev.addProperty("case", currentCase[0]);
                ev.addProperty("hasAmmo", event.hasAmmo());
                ctx.recordEvent("ArrowNockEvent", ev);
            });

            // Case 1: no ammo, default -> FAIL.
            runCase(level, ctx, player, currentCase, overrideSuccess, overrideFail,
                    "no_ammo_default", false, false, false);
            // Case 2: no ammo, event overrides to SUCCESS.
            runCase(level, ctx, player, currentCase, overrideSuccess, overrideFail,
                    "no_ammo_override_success", false, true, false);
            // Case 3: has ammo, default -> CONSUME.
            runCase(level, ctx, player, currentCase, overrideSuccess, overrideFail,
                    "has_ammo_default", true, false, false);
            // Case 4: has ammo, event overrides to FAIL.
            runCase(level, ctx, player, currentCase, overrideSuccess, overrideFail,
                    "has_ammo_override_fail", true, false, true);
        } finally {
            player.stopUsingItem();
            player.getInventory().clearContent();
        }
    }

    private static void runCase(ServerLevel level, ScenarioContext ctx, ServerPlayer player,
                                String[] currentCase, boolean[] overrideSuccess, boolean[] overrideFail,
                                String caseName, boolean giveArrow, boolean doSuccess, boolean doFail) {
        player.stopUsingItem();
        player.getInventory().clearContent();
        ItemStack bow = new ItemStack(Items.BOW);
        player.setItemInHand(InteractionHand.MAIN_HAND, bow);
        if (giveArrow) {
            player.getInventory().setItem(1, new ItemStack(Items.ARROW, 1));
        }
        overrideSuccess[0] = doSuccess;
        overrideFail[0] = doFail;
        currentCase[0] = caseName;
        InteractionResultHolder<ItemStack> result = bow.use(level, player, InteractionHand.MAIN_HAND);
        currentCase[0] = "";

        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("result", result.getResult().name());
        ctx.recordReturn("BowItem.use", out);
    }
}
