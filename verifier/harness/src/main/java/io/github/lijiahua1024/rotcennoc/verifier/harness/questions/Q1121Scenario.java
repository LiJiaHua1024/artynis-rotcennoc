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
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.DyeItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingBookCategory;
import net.minecraft.world.item.crafting.ShulkerBoxColoring;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

/**
 * Q1121: {@code net/minecraft/world/item/crafting/ShulkerBoxColoring#m_5818_} (matches).
 *
 * <p>Covers {@code ShulkerBoxColoring.java.patch#1.1}: checking {@code itemstack.is(Tags.Items.DYES)}
 * instead of {@code itemstack.getItem() instanceof DyeItem}.
 */
public final class Q1121Scenario implements QuestionScenario {
    private static final ResourceLocation UNTAGGED_DYE_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1121_untagged_dye_item");
    private static final ResourceLocation RECIPE_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1121_shulker_coloring");

    @Override
    public String questionId() {
        return "Q1121";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Item untaggedDye = getOrRegisterUntaggedDye();
        ShulkerBoxColoring recipe = new ShulkerBoxColoring(RECIPE_ID, CraftingBookCategory.MISC);

        // Key discriminator: DyeItem subclass not in forge:dyes tag.
        // Forge returns false; reverted vanilla checks instanceof DyeItem and returns true.
        recordMatch(ctx, level, recipe, "shulker_plus_untagged_dye",
                new ItemStack(Items.SHULKER_BOX), new ItemStack(untaggedDye));
        recordMatch(ctx, level, recipe, "shulker_plus_red_dye",
                new ItemStack(Items.SHULKER_BOX), new ItemStack(Items.RED_DYE));
        recordMatch(ctx, level, recipe, "shulker_plus_stick",
                new ItemStack(Items.SHULKER_BOX), new ItemStack(Items.STICK));
        recordMatch(ctx, level, recipe, "two_shulkers",
                new ItemStack(Items.SHULKER_BOX), new ItemStack(Items.SHULKER_BOX));
        recordMatch(ctx, level, recipe, "two_dyes",
                new ItemStack(Items.RED_DYE), new ItemStack(Items.BLUE_DYE));
        recordMatch(ctx, level, recipe, "only_shulker",
                new ItemStack(Items.SHULKER_BOX));
    }

    private static void recordMatch(ScenarioContext ctx, ServerLevel level, ShulkerBoxColoring recipe,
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
        ctx.recordReturn("ShulkerBoxColoring.matches", out);
    }

    @SuppressWarnings("unchecked")
    private static Item getOrRegisterUntaggedDye() {
        Item existing = ForgeRegistries.ITEMS.getValue(UNTAGGED_DYE_ID);
        if (ForgeRegistries.ITEMS.containsKey(UNTAGGED_DYE_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Item> itemReg = (ForgeRegistry<Item>) ForgeRegistries.ITEMS;
        MappedRegistry<?> builtinItems = (MappedRegistry<?>) (Object) BuiltInRegistries.ITEM;
        builtinItems.unfreeze();
        itemReg.unfreeze();
        try {
            Item dye = new DyeItem(DyeColor.RED, new Item.Properties());
            itemReg.register(UNTAGGED_DYE_ID, dye);
            return dye;
        } finally {
            itemReg.freeze();
            builtinItems.freeze();
        }
    }
}
