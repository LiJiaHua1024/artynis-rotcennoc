package io.github.lijiahua1024.rotcennoc.kernel.bridge;

import net.minecraft.world.level.storage.loot.LootPool;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

/**
 * Public kernel bridge allowing patches/ Mixins (which compile against vanilla Minecraft mappings
 * per D15) to invoke Forge-added methods on LootPool via cached MethodHandles.
 */
public final class ArtynisLootBridge {
    private static volatile MethodHandle lootPoolFreeze;
    private static volatile MethodHandle lootPoolGetName;

    private ArtynisLootBridge() {}

    public static void freezePool(LootPool pool) {
        try {
            MethodHandle mh = lootPoolFreeze;
            if (mh == null) {
                mh = MethodHandles.publicLookup().findVirtual(
                        LootPool.class, "freeze", MethodType.methodType(void.class));
                lootPoolFreeze = mh;
            }
            mh.invokeExact(pool);
        } catch (RuntimeException | Error e) {
            throw e;
        } catch (Throwable t) {
            throw new IllegalStateException("Failed to invoke Forge LootPool#freeze()", t);
        }
    }

    public static String getPoolName(LootPool pool) {
        try {
            MethodHandle mh = lootPoolGetName;
            if (mh == null) {
                mh = MethodHandles.publicLookup().findVirtual(
                        LootPool.class, "getName", MethodType.methodType(String.class));
                lootPoolGetName = mh;
            }
            return (String) mh.invokeExact(pool);
        } catch (RuntimeException | Error e) {
            throw e;
        } catch (Throwable t) {
            throw new IllegalStateException("Failed to invoke Forge LootPool#getName()", t);
        }
    }
}
