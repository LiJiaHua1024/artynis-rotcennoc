package io.github.lijiahua1024.rotcennoc.patches.bridge;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagEntry;
import net.minecraft.tags.TagFile;
import net.minecraft.tags.TagLoader;
import net.minecraft.world.level.storage.loot.LootTable;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.List;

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

    private static volatile MethodHandle tagFileCtor3;
    private static volatile MethodHandle tagFileSetFabricRemove;
    private static volatile MethodHandle tagEntryWithSourceCtor3;
    private static volatile MethodHandle tagEntryWithSourceRemove;
    private static volatile MethodHandle fabricTagRemovalIsEntryRemove;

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

    public static TagFile newTagFile(List<TagEntry> entries, boolean replace, List<TagEntry> remove) {
        try {
            MethodHandle mh = tagFileCtor3;
            if (mh == null) {
                mh = MethodHandles.publicLookup().findConstructor(
                        TagFile.class, MethodType.methodType(void.class, List.class, boolean.class, List.class));
                tagFileCtor3 = mh;
            }
            return (TagFile) mh.invokeExact(entries, replace, remove);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    public static void setFabricTagFileRemove(TagFile tagFile, List<TagEntry> remove) {
        try {
            MethodHandle mh = tagFileSetFabricRemove;
            if (mh == null) {
                mh = MethodHandles.publicLookup().findVirtual(
                        TagFile.class, "fabric_setRemove", MethodType.methodType(void.class, List.class));
                tagFileSetFabricRemove = mh;
            }
            mh.invokeExact(tagFile, remove);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    public static TagLoader.EntryWithSource newTagEntryWithSource(TagEntry entry, String source, boolean remove) {
        try {
            MethodHandle mh = tagEntryWithSourceCtor3;
            if (mh == null) {
                mh = MethodHandles.publicLookup().findConstructor(
                        TagLoader.EntryWithSource.class,
                        MethodType.methodType(void.class, TagEntry.class, String.class, boolean.class));
                tagEntryWithSourceCtor3 = mh;
            }
            return (TagLoader.EntryWithSource) mh.invokeExact(entry, source, remove);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    public static boolean isTagEntryRemove(TagLoader.EntryWithSource entry) {
        try {
            MethodHandle mh = tagEntryWithSourceRemove;
            if (mh == null) {
                mh = MethodHandles.publicLookup().findVirtual(
                        TagLoader.EntryWithSource.class, "remove", MethodType.methodType(boolean.class));
                tagEntryWithSourceRemove = mh;
            }
            return (boolean) mh.invokeExact(entry);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    public static boolean isFabricTagEntryRemove(TagLoader.EntryWithSource entry) {
        try {
            MethodHandle mh = fabricTagRemovalIsEntryRemove;
            if (mh == null) {
                Class<?> cls = Class.forName("net.fabricmc.fabric.impl.tag.TagRemovalInternals");
                mh = MethodHandles.publicLookup().findStatic(
                        cls, "isEntryRemove", MethodType.methodType(boolean.class, TagLoader.EntryWithSource.class));
                fabricTagRemovalIsEntryRemove = mh;
            }
            return (boolean) mh.invokeExact(entry);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }
}
