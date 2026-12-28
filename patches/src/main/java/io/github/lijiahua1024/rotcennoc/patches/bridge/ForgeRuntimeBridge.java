package io.github.lijiahua1024.rotcennoc.patches.bridge;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.storage.loot.LootTable;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

/**
 * Cached MethodHandle bridge inside {@code patches/} for invoking Forge-added methods on vanilla
 * classes and Forge runtime classes without touching {@code kernel/} (Task 11 Item 2 boundary) and
 * without repeated reflection on hot paths.
 */
public final class ForgeRuntimeBridge {
    private static volatile MethodHandle lootTableGetId;
    private static volatile MethodHandle lootTableSetId;
    private static volatile MethodHandle lootTableIsFrozen;
    private static volatile MethodHandle lootTableFreeze;

    private ForgeRuntimeBridge() {}

    public static RuntimeException unwrap(Throwable t) {
        if (t instanceof RuntimeException re) {
            return re;
        }
        if (t instanceof Error err) {
            throw err;
        }
        return new IllegalStateException("Forge runtime bridge invocation failed", t);
    }

    public static ResourceLocation getLootTableId(LootTable table) {
        try {
            MethodHandle mh = lootTableGetId;
            if (mh == null) {
                mh = MethodHandles.publicLookup().findVirtual(
                        LootTable.class, "getLootTableId", MethodType.methodType(ResourceLocation.class));
                lootTableGetId = mh;
            }
            return (ResourceLocation) mh.invokeExact(table);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    public static void setLootTableId(LootTable table, ResourceLocation id) {
        try {
            MethodHandle mh = lootTableSetId;
            if (mh == null) {
                mh = MethodHandles.publicLookup().findVirtual(
                        LootTable.class, "setLootTableId", MethodType.methodType(void.class, ResourceLocation.class));
                lootTableSetId = mh;
            }
            mh.invokeExact(table, id);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    public static boolean isLootTableFrozen(LootTable table) {
        try {
            MethodHandle mh = lootTableIsFrozen;
            if (mh == null) {
                mh = MethodHandles.publicLookup().findVirtual(
                        LootTable.class, "isFrozen", MethodType.methodType(boolean.class));
                lootTableIsFrozen = mh;
            }
            return (boolean) mh.invokeExact(table);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    public static void freezeLootTable(LootTable table) {
        try {
            MethodHandle mh = lootTableFreeze;
            if (mh == null) {
                mh = MethodHandles.publicLookup().findVirtual(
                        LootTable.class, "freeze", MethodType.methodType(void.class));
                lootTableFreeze = mh;
            }
            mh.invokeExact(table);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }
}
