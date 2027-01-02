package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.advancements.AdvancementRewards;
import net.minecraft.commands.CommandFunction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;

/**
 * Q0020: {@code net/minecraft/advancements/AdvancementRewards#m_9989_} (grant).
 *
 * <p>Covers {@code patches/net/minecraft/advancements/AdvancementRewards.java.patch#1.1}:
 * passing {@code player.getLuck()} into {@code LootParams.Builder#withLuck(...)}.
 *
 * <p>With {@code minecraft:gameplay/fishing}, fish has weight 85 (quality -1), junk has weight 10
 * (quality -2), and treasure requires open water. At luck 100.0, fish and junk both clamp to 0
 * so zero items drop; on reverted vanilla (luck 0.0), one item drops every time.
 */
public final class Q0020Scenario implements QuestionScenario {
    private static final ResourceLocation FISHING_LOOT = new ResourceLocation("minecraft", "gameplay/fishing");

    @Override
    public String questionId() {
        return "Q0020";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q0020Player", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);
        AttributeInstance luckAttr = player.getAttribute(Attributes.LUCK);
        double prevLuck = luckAttr == null ? 0.0D : luckAttr.getBaseValue();
        AdvancementRewards rewards = new AdvancementRewards(
                0,
                new ResourceLocation[]{FISHING_LOOT},
                new ResourceLocation[0],
                CommandFunction.CacheableFunction.NONE
        );

        try {
            player.getInventory().clearContent();
            if (luckAttr != null) {
                luckAttr.setBaseValue(100.0D);
            }
            rewards.grant(player);
            int highLuckItems = countItems(player, level);

            player.getInventory().clearContent();
            discardDrops(level);
            if (luckAttr != null) {
                luckAttr.setBaseValue(0.0D);
            }
            rewards.grant(player);
            int zeroLuckItems = countItems(player, level);

            JsonObject out = new JsonObject();
            out.addProperty("highLuckHasItems", highLuckItems > 0);
            out.addProperty("highLuckCount", highLuckItems);
            out.addProperty("zeroLuckHasItems", zeroLuckItems > 0);
            ctx.recordReturn("AdvancementRewards.grant", out);
        } finally {
            if (luckAttr != null) {
                luckAttr.setBaseValue(prevLuck);
            }
            player.getInventory().clearContent();
            discardDrops(level);
        }
    }

    private static int countItems(ServerPlayer player, ServerLevel level) {
        int total = 0;
        for (int i = 0; i < player.getInventory().getContainerSize(); i++) {
            ItemStack stack = player.getInventory().getItem(i);
            if (!stack.isEmpty()) {
                total += stack.getCount();
            }
        }
        for (ItemEntity entity : level.getEntitiesOfClass(ItemEntity.class, QuestionArena.ARENA_BOX)) {
            if (!entity.isRemoved()) {
                total += entity.getItem().getCount();
            }
        }
        return total;
    }

    private static void discardDrops(ServerLevel level) {
        for (ItemEntity entity : level.getEntitiesOfClass(ItemEntity.class, QuestionArena.ARENA_BOX)) {
            entity.discard();
        }
    }
}
