package io.github.lijiahua1024.rotcennoc.testmod;

import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.SwordItem;
import net.minecraft.world.item.Tiers;

public class TestNoBookItem extends SwordItem {
    public TestNoBookItem(Properties properties) {
        super(Tiers.IRON, 3, -2.4F, properties);
    }

    @Override
    public boolean isBookEnchantable(ItemStack stack, ItemStack book) {
        TestHooks.emit("IForgeItem.isBookEnchantable",
                "stackItem", stack.getItem().toString(),
                "bookEmpty", book.isEmpty(),
                "result", false);
        return false;
    }
}
