package io.github.lijiahua1024.rotcennoc.testmod;

import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

/**
 * Item with count-dependent max stack size (Forge stack-sensitive IForgeItem#getMaxStackSize)
 * for Task 27 AbstractFurnaceBlockEntity canBurn stack-size branches.
 */
public class TestStackSizeItem extends Item {
    public TestStackSizeItem(Properties properties) {
        super(properties);
    }

    @Override
    public int getMaxStackSize(ItemStack stack) {
        return stack.getCount() >= 16 ? 16 : 32;
    }
}
