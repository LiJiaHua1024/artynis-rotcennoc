package io.github.lijiahua1024.rotcennoc.patches.bridge;

import net.minecraft.world.level.storage.loot.LootContext;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

/**
 * Task 23 looting group bridge: invokes the Forge-added {@code LootContext#getLootingModifier()}
 * method (applied by the patch engine) without compile-time Forge API references.
 */
public final class LootingBridge {
    private static volatile MethodHandle getLootingModifier;

    private LootingBridge() {
    }

    public static int getLootingModifier(LootContext context) {
        try {
            MethodHandle mh = getLootingModifier;
            if (mh == null) {
                mh = MethodHandles.publicLookup().findVirtual(
                        LootContext.class, "getLootingModifier", MethodType.methodType(int.class));
                getLootingModifier = mh;
            }
            return (int) mh.invokeExact(context);
        } catch (Throwable t) {
            if (t instanceof RuntimeException re) {
                throw re;
            }
            if (t instanceof Error err) {
                throw err;
            }
            throw new IllegalStateException("Failed to invoke LootContext#getLootingModifier", t);
        }
    }
}
