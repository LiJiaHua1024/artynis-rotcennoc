package io.github.lijiahua1024.rotcennoc.patches.bridge;

import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

/**
 * Task 23 pickup group bridge: invokes Forge's EntityItemPickupEvent and ItemPickupEvent factories.
 */
public final class ItemPickupBridge {
    private static volatile MethodHandle onItemPickup;
    private static volatile MethodHandle firePlayerItemPickupEvent;

    private ItemPickupBridge() {
    }

    public static int onItemPickup(ItemEntity item, Player player) {
        try {
            MethodHandle mh = onItemPickup;
            if (mh == null) {
                Class<?> factory = Class.forName("net.minecraftforge.event.ForgeEventFactory");
                mh = MethodHandles.publicLookup().findStatic(
                        factory, "onItemPickup",
                        MethodType.methodType(int.class, ItemEntity.class, Player.class));
                onItemPickup = mh;
            }
            return (int) mh.invokeExact(item, player);
        } catch (Throwable t) {
            throw fail(t, "Failed to invoke ForgeEventFactory#onItemPickup");
        }
    }

    public static void firePlayerItemPickupEvent(Player player, ItemEntity item, ItemStack copy) {
        try {
            MethodHandle mh = firePlayerItemPickupEvent;
            if (mh == null) {
                Class<?> factory = Class.forName("net.minecraftforge.event.ForgeEventFactory");
                mh = MethodHandles.publicLookup().findStatic(
                        factory, "firePlayerItemPickupEvent",
                        MethodType.methodType(void.class, Player.class, ItemEntity.class, ItemStack.class));
                firePlayerItemPickupEvent = mh;
            }
            mh.invokeExact(player, item, copy);
        } catch (Throwable t) {
            throw fail(t, "Failed to invoke ForgeEventFactory#firePlayerItemPickupEvent");
        }
    }

    private static RuntimeException fail(Throwable t, String message) {
        if (t instanceof RuntimeException re) {
            return re;
        }
        if (t instanceof Error err) {
            throw err;
        }
        return new IllegalStateException(message, t);
    }
}
