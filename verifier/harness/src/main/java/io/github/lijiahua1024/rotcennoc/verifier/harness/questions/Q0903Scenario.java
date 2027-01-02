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
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.entity.npc.VillagerProfession;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;

/**
 * Q0903: {@code net/minecraft/world/entity/npc/Villager#m_6071_} (mobInteract).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/npc/Villager.java.patch#1.1}:
 * adding {@code && !player.isSecondaryUseActive()} to skip opening the trade screen when sneaking.
 */
public final class Q0903Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0903";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q0903Player", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);
        Villager villager = EntityType.VILLAGER.create(level);
        if (villager == null) {
            throw new IllegalStateException("Failed to create Villager");
        }
        villager.setPos(QuestionArena.ORIGIN.getX() + 0.5, QuestionArena.ORIGIN.getY(), QuestionArena.ORIGIN.getZ() + 0.5);
        villager.setNoAi(true);
        villager.setNoGravity(true);
        villager.setVillagerData(villager.getVillagerData().setProfession(VillagerProfession.FARMER));
        try {
            player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);

            player.setShiftKeyDown(true);
            InteractionResult sneakResult = villager.mobInteract(player, InteractionHand.MAIN_HAND);
            boolean tradingSneak = villager.isTrading();
            villager.setTradingPlayer(null);
            record(ctx, "sneaking", sneakResult, tradingSneak);

            player.setShiftKeyDown(false);
            InteractionResult standResult = villager.mobInteract(player, InteractionHand.MAIN_HAND);
            boolean tradingStand = villager.isTrading();
            villager.setTradingPlayer(null);
            record(ctx, "standing", standResult, tradingStand);

            // Covers IF_ACMPEQ line 258 taken branch (VILLAGER_SPAWN_EGG).
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.VILLAGER_SPAWN_EGG));
            InteractionResult eggResult = villager.mobInteract(player, InteractionHand.MAIN_HAND);
            boolean tradingEgg = villager.isTrading();
            villager.setTradingPlayer(null);
            player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            record(ctx, "spawn_egg", eggResult, tradingEgg);

            // Covers IFNE line 258 taken branch (villager.isSleeping()).
            villager.startSleeping(QuestionArena.ORIGIN);
            InteractionResult sleepResult = villager.mobInteract(player, InteractionHand.MAIN_HAND);
            boolean tradingSleep = villager.isTrading();
            villager.stopSleeping();
            villager.setTradingPlayer(null);
            record(ctx, "sleeping", sleepResult, tradingSleep);
        } finally {
            player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            player.setShiftKeyDown(false);
            if (villager.isSleeping()) {
                villager.stopSleeping();
            }
            villager.setTradingPlayer(null);
            villager.discard();
        }
    }

    private static void record(ScenarioContext ctx, String caseName, InteractionResult result, boolean trading) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("result", result.name());
        out.addProperty("trading", trading);
        ctx.recordReturn("Villager.mobInteract", out);
    }
}
