package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.entity.npc.VillagerProfession;
import net.minecraft.world.entity.npc.VillagerTrades;
import net.minecraft.world.entity.npc.VillagerType;
import net.minecraft.world.item.trading.MerchantOffer;

/**
 * Q0906: {@code net/minecraft/world/entity/npc/VillagerTrades$EmeraldsForVillagerTypeItem#getOffer}.
 *
 * <p>Covers {@code VillagerTrades.java.patch#2.1}: null check on the villager-type trade item
 * lookup so custom/modded {@link VillagerType} values return {@code null} instead of throwing NPE.
 */
public final class Q0906Scenario implements QuestionScenario {
    private static final String UNMAPPED_TYPE_NAME = "q0906_unmapped_type";

    @Override
    public String questionId() {
        return "Q0906";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Int2ObjectMap<VillagerTrades.ItemListing[]> fishermanLevels = VillagerTrades.TRADES.get(VillagerProfession.FISHERMAN);
        VillagerTrades.ItemListing[] level5Listings = fishermanLevels.get(5);

        Villager plainsVillager = new Villager(EntityType.VILLAGER, level);
        plainsVillager.setVillagerData(plainsVillager.getVillagerData().setType(VillagerType.PLAINS));

        Villager customVillager = new Villager(EntityType.VILLAGER, level);
        customVillager.setVillagerData(customVillager.getVillagerData().setType(new VillagerType(UNMAPPED_TYPE_NAME)));

        Pig nonVillager = new Pig(EntityType.PIG, level);

        try {
            RandomSource random = RandomSource.create(seed);
            for (int i = 0; i < level5Listings.length; i++) {
                VillagerTrades.ItemListing listing = level5Listings[i];
                // Case 1: Mapped vanilla VillagerType (PLAINS) -> item != null branch, returns valid offer.
                probeOffer(ctx, "mapped_plains_" + i, listing, plainsVillager, random);

                // Case 2: Unmapped custom VillagerType -> item == null branch returns null on Forge,
                // throws NullPointerException when #2.1 is reverted.
                probeOffer(ctx, "unmapped_custom_" + i, listing, customVillager, random);

                // Case 3: Non-VillagerDataHolder entity -> returns null.
                probeOffer(ctx, "non_villager_" + i, listing, nonVillager, random);
            }
        } finally {
            plainsVillager.discard();
            customVillager.discard();
            nonVillager.discard();
        }
    }

    private static void probeOffer(ScenarioContext ctx, String caseName, VillagerTrades.ItemListing listing,
                                   Entity trader, RandomSource random) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        try {
            MerchantOffer offer = listing.getOffer(trader, random);
            out.addProperty("exception", "none");
            out.addProperty("offerNull", offer == null);
            if (offer != null) {
                out.addProperty("costItem", BuiltInRegistries.ITEM.getKey(offer.getBaseCostA().getItem()).toString());
                out.addProperty("costCount", offer.getBaseCostA().getCount());
                out.addProperty("resultItem", BuiltInRegistries.ITEM.getKey(offer.getResult().getItem()).toString());
                out.addProperty("resultCount", offer.getResult().getCount());
                out.addProperty("maxUses", offer.getMaxUses());
                out.addProperty("xp", offer.getXp());
            } else {
                out.add("costItem", JsonNull.INSTANCE);
                out.add("resultItem", JsonNull.INSTANCE);
            }
        } catch (RuntimeException e) {
            out.addProperty("exception", e.getClass().getSimpleName());
            out.addProperty("offerNull", true);
        }
        ctx.recordReturn("EmeraldsForVillagerTypeItem.getOffer", out);
    }
}
