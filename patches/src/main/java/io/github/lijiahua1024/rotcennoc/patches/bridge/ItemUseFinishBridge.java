package io.github.lijiahua1024.rotcennoc.patches.bridge;

import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

/**
 * Task 23 living2 group bridge: invokes Forge's
 * {@code ForgeEventFactory#onItemUseFinish(LivingEntity, ItemStack, int, ItemStack)}.
 */
public final class ItemUseFinishBridge {
    private static volatile MethodHandle onItemUseFinish;

    private ItemUseFinishBridge() {
    }

    public static ItemStack onItemUseFinish(LivingEntity entity, ItemStack item, int duration, ItemStack result) {
        try {
            MethodHandle mh = onItemUseFinish;
            if (mh == null) {
                Class<?> factory = Class.forName("net.minecraftforge.event.ForgeEventFactory");
                mh = MethodHandles.publicLookup().findStatic(
                        factory, "onItemUseFinish",
                        MethodType.methodType(ItemStack.class, LivingEntity.class, ItemStack.class, int.class, ItemStack.class));
                onItemUseFinish = mh;
            }
            return (ItemStack) mh.invokeExact(entity, item, duration, result);
        } catch (Throwable t) {
            if (t instanceof RuntimeException re) {
                throw re;
            }
            if (t instanceof Error err) {
                throw err;
            }
            throw new IllegalStateException("Failed to invoke ForgeEventFactory#onItemUseFinish", t);
        }
    }
}
