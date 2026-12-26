package net.minecraftforge.registries;

import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.Item;

public class ForgeRegistries {
    public static final IForgeRegistry<Item> ITEMS = value ->
            BuiltInRegistries.ITEM.getResourceKey(value)
                    .flatMap(BuiltInRegistries.ITEM::getHolder)
                    .orElseThrow(() -> new IllegalStateException("Item not registered: " + value));
}
