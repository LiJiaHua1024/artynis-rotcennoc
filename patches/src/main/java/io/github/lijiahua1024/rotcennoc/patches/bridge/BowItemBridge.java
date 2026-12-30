package io.github.lijiahua1024.rotcennoc.patches.bridge;

import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.item.ArrowItem;
import net.minecraft.world.item.BowItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

/**
 * Task 23 bow group bridge: invokes Forge's ArrowLooseEvent factory and the
 * Forge-added BowItem#customArrow / ArrowItem#isInfinite hooks.
 */
public final class BowItemBridge {
    private static volatile MethodHandle onArrowLoose;
    private static volatile MethodHandle customArrow;
    private static volatile MethodHandle isInfinite;

    private BowItemBridge() {
    }

    public static int onArrowLoose(ItemStack stack, Level level, Player player, int charge, boolean hasAmmo) {
        try {
            MethodHandle mh = onArrowLoose;
            if (mh == null) {
                Class<?> factory = Class.forName("net.minecraftforge.event.ForgeEventFactory");
                mh = MethodHandles.publicLookup().findStatic(
                        factory, "onArrowLoose",
                        MethodType.methodType(int.class, ItemStack.class, Level.class, Player.class, int.class, boolean.class));
                onArrowLoose = mh;
            }
            return (int) mh.invokeExact(stack, level, player, charge, hasAmmo);
        } catch (Throwable t) {
            throw fail(t, "Failed to invoke ForgeEventFactory#onArrowLoose");
        }
    }

    public static AbstractArrow customArrow(BowItem bow, AbstractArrow arrow) {
        try {
            MethodHandle mh = customArrow;
            if (mh == null) {
                mh = MethodHandles.publicLookup().findVirtual(
                        BowItem.class, "customArrow",
                        MethodType.methodType(AbstractArrow.class, AbstractArrow.class));
                customArrow = mh;
            }
            return (AbstractArrow) mh.invokeExact(bow, arrow);
        } catch (Throwable t) {
            throw fail(t, "Failed to invoke BowItem#customArrow");
        }
    }

    public static boolean isInfinite(ArrowItem item, ItemStack arrow, ItemStack bow, Player player) {
        try {
            MethodHandle mh = isInfinite;
            if (mh == null) {
                mh = MethodHandles.publicLookup().findVirtual(
                        ArrowItem.class, "isInfinite",
                        MethodType.methodType(boolean.class, ItemStack.class, ItemStack.class, Player.class));
                isInfinite = mh;
            }
            return (boolean) mh.invokeExact(item, arrow, bow, player);
        } catch (Throwable t) {
            throw fail(t, "Failed to invoke ArrowItem#isInfinite");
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
