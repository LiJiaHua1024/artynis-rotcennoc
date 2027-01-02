package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.DiggerItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.PickaxeItem;
import net.minecraft.world.item.Tier;
import net.minecraft.world.item.Tiers;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.common.TierSortingRegistry;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

import java.util.List;

/**
 * Q1034: {@code net/minecraft/world/item/DiggerItem#m_8096_} (isCorrectToolForDrops(BlockState)).
 *
 * <p>Covers {@code DiggerItem.java.patch#1.2}: using {@link TierSortingRegistry} when
 * {@link TierSortingRegistry#isTierSorted(Tier)} is true, and falling back to vanilla tier
 * level checks when false.
 */
public final class Q1034Scenario implements QuestionScenario {
    private static final ResourceLocation SORTED_TIER_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1034_sorted_level0_tier");
    private static final ResourceLocation SORTED_PICK_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1034_sorted_level0_pickaxe");
    private static final ResourceLocation UNSORTED_PICK_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1034_unsorted_level3_pickaxe");

    @Override
    public String questionId() {
        return "Q1034";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Tier sortedTier = getOrRegisterSortedTier();
        Tier unsortedTier = new Level3Tier();

        DiggerItem sortedPick = getOrRegisterPick(SORTED_PICK_ID, sortedTier);
        DiggerItem unsortedPick = getOrRegisterPick(UNSORTED_PICK_ID, unsortedTier);

        // Key discriminator: sortedTier has vanilla getLevel()==3 but is sorted between WOOD and STONE.
        // Forge returns false for OBSIDIAN/IRON_ORE; reverted vanilla checks level < 3 and returns true.
        probe(ctx, "sorted_lvl3_obsidian", sortedPick, Blocks.OBSIDIAN.defaultBlockState());
        probe(ctx, "sorted_lvl3_iron_ore", sortedPick, Blocks.IRON_ORE.defaultBlockState());
        probe(ctx, "sorted_lvl3_dirt", sortedPick, Blocks.DIRT.defaultBlockState());

        // Covers isTierSorted == false fallback branch.
        probe(ctx, "unsorted_lvl3_obsidian", unsortedPick, Blocks.OBSIDIAN.defaultBlockState());
        probe(ctx, "unsorted_lvl3_iron_ore", unsortedPick, Blocks.IRON_ORE.defaultBlockState());

        // Vanilla tools cover standard branches.
        probe(ctx, "wood_stone", (DiggerItem) Items.WOODEN_PICKAXE, Blocks.STONE.defaultBlockState());
        probe(ctx, "iron_diamond_ore", (DiggerItem) Items.IRON_PICKAXE, Blocks.DIAMOND_ORE.defaultBlockState());
        probe(ctx, "diamond_obsidian", (DiggerItem) Items.DIAMOND_PICKAXE, Blocks.OBSIDIAN.defaultBlockState());
    }

    private static void probe(ScenarioContext ctx, String caseName, DiggerItem tool, BlockState state) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("tierSorted", TierSortingRegistry.isTierSorted(tool.getTier()));
        out.addProperty("tierLevel", tool.getTier().getLevel());
        out.addProperty("correct", tool.isCorrectToolForDrops(state));
        ctx.recordReturn("DiggerItem.isCorrectToolForDrops", out);
    }

    private static Tier getOrRegisterSortedTier() {
        Tier existing = TierSortingRegistry.byName(SORTED_TIER_ID);
        if (existing != null) {
            return existing;
        }
        return TierSortingRegistry.registerTier(
                new Level3Tier(),
                SORTED_TIER_ID,
                List.of(Tiers.WOOD),
                List.of(Tiers.STONE)
        );
    }

    @SuppressWarnings("unchecked")
    private static DiggerItem getOrRegisterPick(ResourceLocation id, Tier tier) {
        Item existing = ForgeRegistries.ITEMS.getValue(id);
        if (ForgeRegistries.ITEMS.containsKey(id) && existing instanceof DiggerItem digger) {
            return digger;
        }
        ForgeRegistry<Item> itemReg = (ForgeRegistry<Item>) ForgeRegistries.ITEMS;
        MappedRegistry<?> builtinItems = (MappedRegistry<?>) (Object) BuiltInRegistries.ITEM;
        builtinItems.unfreeze();
        itemReg.unfreeze();
        try {
            DiggerItem pick = new PickaxeItem(tier, 1, -2.8F, new Item.Properties());
            itemReg.register(id, pick);
            return pick;
        } finally {
            itemReg.freeze();
            builtinItems.freeze();
        }
    }

    private static final class Level0Tier implements Tier {
        @Override
        public int getUses() {
            return 100;
        }

        @Override
        public float getSpeed() {
            return 4.0F;
        }

        @Override
        public float getAttackDamageBonus() {
            return 1.0F;
        }

        @Override
        public int getLevel() {
            return 0;
        }

        @Override
        public int getEnchantmentValue() {
            return 10;
        }

        @Override
        public Ingredient getRepairIngredient() {
            return Ingredient.EMPTY;
        }
    }

    private static final class Level3Tier implements Tier {
        @Override
        public int getUses() {
            return 100;
        }

        @Override
        public float getSpeed() {
            return 4.0F;
        }

        @Override
        public float getAttackDamageBonus() {
            return 1.0F;
        }

        @Override
        public int getLevel() {
            return 3;
        }

        @Override
        public int getEnchantmentValue() {
            return 10;
        }

        @Override
        public Ingredient getRepairIngredient() {
            return Ingredient.EMPTY;
        }
    }
}
