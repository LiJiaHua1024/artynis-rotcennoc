package io.github.lijiahua1024.rotcennoc.testmod;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

public class TestShareTagItem extends Item {
    public TestShareTagItem(Properties properties) {
        super(properties);
    }

    @Override
    public boolean shouldOverrideMultiplayerNbt() {
        return false;
    }

    @Override
    public boolean isDamageable(ItemStack stack) {
        return TestHooks.shareTagItemDamageable;
    }

    @Override
    public @Nullable CompoundTag getShareTag(ItemStack stack) {
        CompoundTag orig = stack.getTag();
        CompoundTag shared = orig == null ? new CompoundTag() : orig.copy();
        shared.remove("secret");
        shared.putInt("shared_marker", 42);
        TestHooks.emit("IForgeItem.getShareTag",
                "orig", orig == null ? "null" : orig.toString(),
                "shared", shared.toString());
        return shared;
    }

    @Override
    public void readShareTag(ItemStack stack, @Nullable CompoundTag nbt) {
        TestHooks.emit("IForgeItem.readShareTag",
                "nbt", nbt == null ? "null" : nbt.toString());
        CompoundTag copy = nbt == null ? null : nbt.copy();
        if (copy != null) {
            copy.putBoolean("read_share_applied", true);
        }
        stack.setTag(copy);
    }
}
