package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.trading.MerchantOffer;
import net.minecraft.world.level.GameType;
import net.minecraftforge.event.entity.player.TradeWithVillagerEvent;

import java.util.UUID;

/**
 * Q0900: {@code net/minecraft/world/entity/npc/AbstractVillager#m_6996_} (notifyTrade).
 *
 * <p>Covers {@code AbstractVillager.java.patch#1.1}: posting
 * {@code TradeWithVillagerEvent(this.tradingPlayer, offer, this)}.
 */
public final class Q0900Scenario implements QuestionScenario {
    private static final UUID VILLAGER_UUID = UUID.fromString("00000000-0000-4000-8000-000000000900");

    @Override
    public String questionId() {
        return "Q0900";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q0900Player", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);
        Villager villager = EntityType.VILLAGER.create(level);
        villager.setUUID(VILLAGER_UUID);
        villager.setNoAi(true);
        villager.setNoGravity(true);
        villager.moveTo(QuestionArena.ORIGIN.getX() + 1.5, QuestionArena.ORIGIN.getY(),
                QuestionArena.ORIGIN.getZ() + 0.5, 0.0F, 0.0F);
        level.addFreshEntity(villager);

        MerchantOffer offer = new MerchantOffer(
                new ItemStack(Items.EMERALD, 2),
                new ItemStack(Items.BREAD, 4),
                10,
                3,
                0.05F
        );

        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((TradeWithVillagerEvent event) -> {
                if (event.getAbstractVillager() != villager) {
                    return;
                }
                JsonObject ev = new JsonObject();
                ev.addProperty("player", event.getEntity() == null ? "null" : event.getEntity().getGameProfile().getName());
                ev.addProperty("villagerType", BuiltInRegistries.ENTITY_TYPE.getKey(event.getAbstractVillager().getType()).toString());
                ev.addProperty("resultItem", BuiltInRegistries.ITEM.getKey(event.getMerchantOffer().getResult().getItem()).toString());
                ev.addProperty("resultCount", event.getMerchantOffer().getResult().getCount());
                ev.addProperty("usesAfter", event.getMerchantOffer().getUses());
                ctx.recordEvent("TradeWithVillagerEvent", ev);
            });

            villager.setTradingPlayer(player);
            villager.notifyTrade(offer);

            JsonObject out = new JsonObject();
            out.addProperty("usesAfter", offer.getUses());
            out.addProperty("villagerXp", villager.getVillagerXp());
            ctx.recordReturn("AbstractVillager.notifyTrade", out);
        } finally {
            villager.setTradingPlayer(null);
            villager.discard();
        }
    }
}
