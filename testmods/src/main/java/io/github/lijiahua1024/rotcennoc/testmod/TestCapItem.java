package io.github.lijiahua1024.rotcennoc.testmod;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.common.capabilities.ICapabilityProvider;
import org.jetbrains.annotations.Nullable;

public class TestCapItem extends Item {
    public TestCapItem(Properties properties) {
        super(properties);
    }

    @Override
    public @Nullable ICapabilityProvider initCapabilities(ItemStack stack, @Nullable CompoundTag nbt) {
        TestHooks.emit("IForgeItem.initCapabilities",
                "hasNbt", nbt != null,
                "nbt", nbt == null ? "null" : nbt.toString());
        return new TestCounterCapability.Provider(TestHooks.defaultItemCapValue);
    }

    @Override
    public boolean isDamageable(ItemStack stack) {
        return TestHooks.capItemDamageable;
    }
}
