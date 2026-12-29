package io.github.lijiahua1024.rotcennoc.patches.bridge;

import io.github.lijiahua1024.rotcennoc.kernel.KernelConfig;
import net.minecraft.client.color.block.BlockColors;
import net.minecraft.client.color.item.ItemColors;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

/**
 * Client-only Forge hook bridge for the color registry conflict group. Kept separate from
 * {@link ForgeRuntimeBridge} so dedicated-server JVMs never resolve client-only classes.
 */
public final class ClientColorBridge {
    private static volatile MethodHandle forgeHooksClientOnBlockColorsInit;
    private static volatile MethodHandle forgeHooksClientOnItemColorsInit;

    private ClientColorBridge() {}

    private static RuntimeException unwrap(Throwable t) {
        if (t instanceof RuntimeException re) {
            return re;
        }
        if (t instanceof Error err) {
            throw err;
        }
        return new IllegalStateException("Client color bridge invocation failed", t);
    }

    public static void onBlockColorsInit(BlockColors blockColors) {
        if (!KernelConfig.isEnabled()) {
            return;
        }
        try {
            MethodHandle mh = forgeHooksClientOnBlockColorsInit;
            if (mh == null) {
                Class<?> cls = Class.forName("net.minecraftforge.client.ForgeHooksClient");
                mh = MethodHandles.publicLookup().findStatic(
                        cls, "onBlockColorsInit",
                        MethodType.methodType(void.class, BlockColors.class));
                forgeHooksClientOnBlockColorsInit = mh;
            }
            mh.invokeExact(blockColors);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    public static void onItemColorsInit(ItemColors itemColors, BlockColors blockColors) {
        if (!KernelConfig.isEnabled()) {
            return;
        }
        try {
            MethodHandle mh = forgeHooksClientOnItemColorsInit;
            if (mh == null) {
                Class<?> cls = Class.forName("net.minecraftforge.client.ForgeHooksClient");
                mh = MethodHandles.publicLookup().findStatic(
                        cls, "onItemColorsInit",
                        MethodType.methodType(void.class, ItemColors.class, BlockColors.class));
                forgeHooksClientOnItemColorsInit = mh;
            }
            mh.invokeExact(itemColors, blockColors);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }
}
