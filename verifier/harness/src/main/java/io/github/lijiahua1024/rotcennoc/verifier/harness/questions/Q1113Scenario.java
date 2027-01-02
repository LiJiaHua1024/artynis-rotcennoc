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
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.CraftingContainer;
import net.minecraft.world.inventory.TransientCraftingContainer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingBookCategory;
import net.minecraft.world.item.crafting.RepairItemRecipe;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

/**
 * Q1113: {@code net/minecraft/world/item/crafting/RepairItemRecipe#m_5818_} (matches).
 *
 * <p>Covers {@code RepairItemRecipe.java.patch#1.1}: checking {@code itemstack.getItem() != itemstack1.getItem()}
 * and {@code !itemstack1.isRepairable()} instead of {@code !itemstack1.getItem().canBeDepleted()}.
 */
public final class Q1113Scenario implements QuestionScenario {
    private static final ResourceLocation NO_REPAIR_ITEM_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1113_non_repairable_item");
    private static final ResourceLocation RECIPE_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1113_repair_recipe");

    @Override
    public String questionId() {
        return "Q1113";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Item nonRepairable = getOrRegisterNonRepairableItem();
        RepairItemRecipe recipe = new RepairItemRecipe(RECIPE_ID, CraftingBookCategory.MISC);

        ItemStack nr1 = new ItemStack(nonRepairable);
        nr1.setDamageValue(10);
        ItemStack nr2 = new ItemStack(nonRepairable);
        nr2.setDamageValue(20);
        recordMatch(ctx, level, recipe, "custom_non_repairable_pair", nr1, nr2);

        ItemStack pick1 = new ItemStack(Items.IRON_PICKAXE);
        pick1.setDamageValue(15);
        ItemStack pick2 = new ItemStack(Items.IRON_PICKAXE);
        pick2.setDamageValue(25);
        recordMatch(ctx, level, recipe, "vanilla_iron_pickaxe_pair", pick1, pick2);

        recordMatch(ctx, level, recipe, "mismatched_items", pick1, new ItemStack(Items.STONE_PICKAXE));
        recordMatch(ctx, level, recipe, "stacked_count_2", new ItemStack(Items.IRON_PICKAXE, 2), pick2);
        recordMatch(ctx, level, recipe, "single_item", pick1);
        recordMatch(ctx, level, recipe, "three_items", pick1, pick2, new ItemStack(Items.IRON_PICKAXE));
        recordMatch(ctx, level, recipe, "non_damageable_pair", new ItemStack(Items.APPLE), new ItemStack(Items.APPLE));
    }

    private static void recordMatch(ScenarioContext ctx, ServerLevel level, RepairItemRecipe recipe,
                                    String caseName, ItemStack... stacks) {
        AbstractContainerMenu menu = new AbstractContainerMenu(null, 0) {
            @Override
            public ItemStack quickMoveStack(Player player, int index) {
                return ItemStack.EMPTY;
            }

            @Override
            public boolean stillValid(Player player) {
                return true;
            }
        };
        CraftingContainer grid = new TransientCraftingContainer(menu, 3, 3);
        for (int i = 0; i < stacks.length; i++) {
            grid.setItem(i, stacks[i]);
        }
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("matches", recipe.matches(grid, level));
        ctx.recordReturn("RepairItemRecipe.matches", out);
    }

    @SuppressWarnings("unchecked")
    private static Item getOrRegisterNonRepairableItem() {
        Item existing = ForgeRegistries.ITEMS.getValue(NO_REPAIR_ITEM_ID);
        if (ForgeRegistries.ITEMS.containsKey(NO_REPAIR_ITEM_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Item> itemReg = (ForgeRegistry<Item>) ForgeRegistries.ITEMS;
        MappedRegistry<?> builtinItems = (MappedRegistry<?>) (Object) BuiltInRegistries.ITEM;
        builtinItems.unfreeze();
        itemReg.unfreeze();
        try {
            Item item = new Item(new Item.Properties().durability(50)) {
                @Override
                public boolean isRepairable(ItemStack stack) {
                    return false;
                }
            };
            itemReg.register(NO_REPAIR_ITEM_ID, item);
            return item;
        } finally {
            itemReg.freeze();
            builtinItems.freeze();
        }
    }
}
