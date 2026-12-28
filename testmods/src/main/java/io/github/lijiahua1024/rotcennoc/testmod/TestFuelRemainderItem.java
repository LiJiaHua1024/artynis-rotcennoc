package io.github.lijiahua1024.rotcennoc.testmod;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.RecipeType;
import org.jetbrains.annotations.Nullable;

/**
 * Forge test item for Task 11 Group 3 (Furnace & BrewingStand conflicts).
 * Deliberately omits vanilla craftRemainder so only Forge IForgeItem hooks supply burn time
 * (recipe-type-sensitive) and stack-sensitive crafting remainder.
 */
public class TestFuelRemainderItem extends Item {
    public TestFuelRemainderItem(Properties properties) {
        super(properties);
    }

    @Override
    public int getBurnTime(ItemStack itemStack, @Nullable RecipeType<?> recipeType) {
        if (recipeType == RecipeType.SMELTING) {
            return 240;
        }
        if (recipeType == RecipeType.BLASTING) {
            return 120;
        }
        if (recipeType == null) {
            return 180;
        }
        return 90;
    }

    @Override
    public boolean hasCraftingRemainingItem(ItemStack stack) {
        return true;
    }

    @Override
    public ItemStack getCraftingRemainingItem(ItemStack itemStack) {
        ItemStack rem = new ItemStack(Items.GLASS_BOTTLE);
        CompoundTag outTag = new CompoundTag();
        String marker = "furnace_or_brew";
        if (itemStack.hasTag() && itemStack.getTag().contains("rem_tag")) {
            marker = itemStack.getTag().getString("rem_tag");
        }
        outTag.putString("forge_rem", marker);
        rem.setTag(outTag);
        return rem;
    }
}
