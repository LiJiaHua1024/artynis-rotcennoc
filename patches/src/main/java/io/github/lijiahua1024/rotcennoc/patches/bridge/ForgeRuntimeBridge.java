package io.github.lijiahua1024.rotcennoc.patches.bridge;

import net.minecraft.core.NonNullList;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagEntry;
import net.minecraft.tags.TagFile;
import net.minecraft.tags.TagLoader;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.Hopper;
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

    private static volatile MethodHandle forgeHooksGetBurnTime;
    private static volatile MethodHandle itemStackHasCraftingRemainingItem;
    private static volatile MethodHandle itemStackGetCraftingRemainingItem;
    private static volatile MethodHandle itemStackGetFabricRecipeRemainder;
    private static volatile MethodHandle forgeEventOnPotionAttemptBrew;
    private static volatile MethodHandle brewingRegistryBrewPotions;
    private static volatile MethodHandle forgeEventOnPotionBrewed;
    private static volatile MethodHandle hopperExtractHookHandle;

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

    public static int getBurnTime(ItemStack stack, RecipeType<?> recipeType) {
        try {
            MethodHandle mh = forgeHooksGetBurnTime;
            if (mh == null) {
                Class<?> cls = Class.forName("net.minecraftforge.common.ForgeHooks");
                mh = MethodHandles.publicLookup().findStatic(
                        cls, "getBurnTime",
                        MethodType.methodType(int.class, ItemStack.class, RecipeType.class));
                forgeHooksGetBurnTime = mh;
            }
            return (int) mh.invokeExact(stack, recipeType);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    public static boolean hasCraftingRemainingItem(ItemStack stack) {
        try {
            MethodHandle mh = itemStackHasCraftingRemainingItem;
            if (mh == null) {
                mh = MethodHandles.publicLookup().findVirtual(
                        ItemStack.class, "hasCraftingRemainingItem",
                        MethodType.methodType(boolean.class));
                itemStackHasCraftingRemainingItem = mh;
            }
            return (boolean) mh.invokeExact(stack);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    public static ItemStack getCraftingRemainingItem(ItemStack stack) {
        try {
            MethodHandle mh = itemStackGetCraftingRemainingItem;
            if (mh == null) {
                mh = MethodHandles.publicLookup().findVirtual(
                        ItemStack.class, "getCraftingRemainingItem",
                        MethodType.methodType(ItemStack.class));
                itemStackGetCraftingRemainingItem = mh;
            }
            return (ItemStack) mh.invokeExact(stack);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    public static ItemStack getFabricRecipeRemainder(ItemStack stack) {
        try {
            MethodHandle mh = itemStackGetFabricRecipeRemainder;
            if (mh == null) {
                mh = MethodHandles.publicLookup().findVirtual(
                        ItemStack.class, "getRecipeRemainder",
                        MethodType.methodType(ItemStack.class));
                itemStackGetFabricRecipeRemainder = mh;
            }
            return (ItemStack) mh.invokeExact(stack);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    /**
     * Returns true when {@code stack} explicitly customizes Fabric API's {@code FabricItem#getRecipeRemainder}
     * beyond the vanilla {@link Item#getCraftingRemainingItem()} default.
     */
    public static boolean hasCustomFabricRecipeRemainder(ItemStack stack) {
        if (stack.isEmpty()) {
            return false;
        }
        ItemStack fabricRem = getFabricRecipeRemainder(stack);
        if (fabricRem.isEmpty()) {
            return false;
        }
        Item vanillaRem = stack.getItem().getCraftingRemainingItem();
        return vanillaRem == null
                || !fabricRem.is(vanillaRem)
                || fabricRem.hasTag()
                || fabricRem.getCount() != 1;
    }

    public static boolean onPotionAttemptBrew(NonNullList<ItemStack> items) {
        try {
            MethodHandle mh = forgeEventOnPotionAttemptBrew;
            if (mh == null) {
                Class<?> cls = Class.forName("net.minecraftforge.event.ForgeEventFactory");
                mh = MethodHandles.publicLookup().findStatic(
                        cls, "onPotionAttemptBrew",
                        MethodType.methodType(boolean.class, NonNullList.class));
                forgeEventOnPotionAttemptBrew = mh;
            }
            return (boolean) mh.invokeExact(items);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    public static void brewPotions(NonNullList<ItemStack> inputs, ItemStack ingredient, int[] inputIndexes) {
        try {
            MethodHandle mh = brewingRegistryBrewPotions;
            if (mh == null) {
                Class<?> cls = Class.forName("net.minecraftforge.common.brewing.BrewingRecipeRegistry");
                mh = MethodHandles.publicLookup().findStatic(
                        cls, "brewPotions",
                        MethodType.methodType(void.class, NonNullList.class, ItemStack.class, int[].class));
                brewingRegistryBrewPotions = mh;
            }
            mh.invokeExact(inputs, ingredient, inputIndexes);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    public static void onPotionBrewed(NonNullList<ItemStack> items) {
        try {
            MethodHandle mh = forgeEventOnPotionBrewed;
            if (mh == null) {
                Class<?> cls = Class.forName("net.minecraftforge.event.ForgeEventFactory");
                mh = MethodHandles.publicLookup().findStatic(
                        cls, "onPotionBrewed",
                        MethodType.methodType(void.class, NonNullList.class));
                forgeEventOnPotionBrewed = mh;
            }
            mh.invokeExact(items);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    public static Boolean hopperExtractHook(Level level, Hopper hopper) {
        try {
            MethodHandle mh = hopperExtractHookHandle;
            if (mh == null) {
                Class<?> cls = Class.forName("net.minecraftforge.items.VanillaInventoryCodeHooks");
                mh = MethodHandles.publicLookup().findStatic(
                        cls, "extractHook",
                        MethodType.methodType(Boolean.class, Level.class, Hopper.class));
                hopperExtractHookHandle = mh;
            }
            return (Boolean) mh.invokeExact(level, hopper);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }
}
