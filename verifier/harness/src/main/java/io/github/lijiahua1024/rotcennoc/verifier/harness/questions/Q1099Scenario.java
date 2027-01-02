package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.NbtJson;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.NonNullList;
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
import net.minecraft.world.item.crafting.BookCloningRecipe;
import net.minecraft.world.item.crafting.CraftingBookCategory;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

/**
 * Q1099: {@code net/minecraft/world/item/crafting/BookCloningRecipe#m_7457_} (getRemainingItems).
 *
 * <p>Covers {@code patches/net/minecraft/world/item/crafting/BookCloningRecipe.java.patch#1.1}:
 * uses stack-aware {@code hasCraftingRemainingItem()} / {@code getCraftingRemainingItem()}
 * instead of the item-level vanilla methods.
 */
public final class Q1099Scenario implements QuestionScenario {
    private static final ResourceLocation CUSTOM_ITEM_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1099_remainder_item");
    private static final ResourceLocation RECIPE_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1099_book_cloning");

    @Override
    public String questionId() {
        return "Q1099";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Item customItem = getOrRegisterRemainderItem();
        BookCloningRecipe recipe = new BookCloningRecipe(RECIPE_ID, CraftingBookCategory.MISC);

        AbstractContainerMenu menu = new AbstractContainerMenu(null, -1) {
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
        grid.setItem(0, new ItemStack(customItem));
        grid.setItem(1, new ItemStack(Items.WRITTEN_BOOK));
        grid.setItem(2, new ItemStack(Items.WRITABLE_BOOK));

        NonNullList<ItemStack> remaining = recipe.getRemainingItems(grid);
        JsonObject out = new JsonObject();
        JsonArray arr = new JsonArray();
        for (int i = 0; i < remaining.size(); i++) {
            JsonObject slot = new JsonObject();
            slot.addProperty("slot", i);
            slot.add("stack", NbtJson.itemStack(remaining.get(i)));
            arr.add(slot);
        }
        out.add("remaining", arr);
        ctx.recordReturn("BookCloningRecipe.getRemainingItems", out);
    }

    @SuppressWarnings("unchecked")
    private static Item getOrRegisterRemainderItem() {
        Item existing = ForgeRegistries.ITEMS.getValue(CUSTOM_ITEM_ID);
        if (ForgeRegistries.ITEMS.containsKey(CUSTOM_ITEM_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Item> itemReg = (ForgeRegistry<Item>) ForgeRegistries.ITEMS;
        MappedRegistry<?> builtinItems = (MappedRegistry<?>) (Object) BuiltInRegistries.ITEM;
        builtinItems.unfreeze();
        itemReg.unfreeze();
        try {
            Item item = new Item(new Item.Properties()) {
                @Override
                public boolean hasCraftingRemainingItem(ItemStack stack) {
                    return true;
                }

                @Override
                public ItemStack getCraftingRemainingItem(ItemStack stack) {
                    return new ItemStack(Items.EMERALD);
                }
            };
            itemReg.register(CUSTOM_ITEM_ID, item);
            return item;
        } finally {
            itemReg.freeze();
            builtinItems.freeze();
        }
    }
}
