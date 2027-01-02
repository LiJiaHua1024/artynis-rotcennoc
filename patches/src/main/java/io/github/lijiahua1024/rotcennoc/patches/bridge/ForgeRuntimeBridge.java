package io.github.lijiahua1024.rotcennoc.patches.bridge;

import com.google.common.collect.Multimap;
import com.mojang.serialization.Dynamic;
import net.fabricmc.fabric.api.entity.event.v1.EntitySleepEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.NonNullList;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.ServerPlayerGameMode;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.tags.TagEntry;
import net.minecraft.tags.TagFile;
import net.minecraft.tags.TagLoader;
import net.minecraft.util.datafix.fixes.StructuresBecomeConfiguredFix;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BucketItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.Hopper;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.portal.PortalInfo;
import net.minecraft.world.level.storage.loot.LootTable;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import org.jetbrains.annotations.Nullable;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.RecordComponent;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;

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

    // Group 4: ServerPlayerGameMode
    private static volatile MethodHandle forgeHooksOnBlockBreakEvent;
    private static volatile MethodHandle itemStackOnBlockStartBreak;
    private static volatile MethodHandle blockStateCanHarvestBlock;
    private static volatile MethodHandle forgeEventOnPlayerDestroyItem;
    private static volatile MethodHandle gameModeRemoveBlock;

    // Group 4: ServerPlayer, Player, LivingEntity sleep & tick
    private static volatile MethodHandle forgeEventOnPlayerSleepInBed;
    private static volatile MethodHandle sleepingTimeEventCtor;
    private static volatile Object forgeEventBusInstance;
    private static volatile MethodHandle forgeEventBusPost;
    private static volatile MethodHandle forgeEventGetResult;
    private static volatile Object forgeResultAllow;
    private static volatile Object forgeResultDeny;
    private static volatile MethodHandle forgeEventOnPlayerPreTick;
    private static volatile MethodHandle forgeEventOnPlayerPostTick;
    private static volatile MethodHandle blockStateIsBed;
    private static volatile MethodHandle blockStateGetBedDirection;
    private static volatile MethodHandle blockStateSetBedOccupied;

    private static final ThreadLocal<Boolean> FORGE_ALLOW_SLEEP_TIME = new ThreadLocal<>();
    private static final AtomicBoolean SLEEP_TIME_BRIDGE_REGISTERED = new AtomicBoolean(false);

    // Group 4: Entity#changeDimension
    private static volatile MethodHandle forgeHooksOnTravelToDimension;
    private static volatile MethodHandle entityChangeDimension2;
    private static volatile MethodHandle entityCustomTeleportTargetGetter;
    private static volatile MethodHandle serverPlayerCustomTeleportTargetGetter;

    // Group 4: BucketItem#playEmptySound
    private static volatile MethodHandle bucketItemGetFluid;
    private static volatile MethodHandle fluidGetFluidType;
    private static volatile Object soundActionBucketEmpty;
    private static volatile MethodHandle fluidTypeGetSound;

    // Group 4: ItemStack#getAttributeModifiers & isCorrectToolForDrops
    private static volatile MethodHandle itemGetForgeAttributeModifiers;
    private static volatile MethodHandle forgeHooksGetAttributeModifiers;
    private static volatile MethodHandle itemIsForgeCorrectToolForDrops;

    // Group 4: StructuresBecomeConfiguredFix#findUpdatedStructureType
    private static volatile MethodHandle forgeHooksGetStructureConversion;
    private static volatile MethodHandle forgeHooksCheckStructureNamespace;
    private static volatile MethodHandle conversionGetFallback;
    private static volatile MethodHandle conversionGetBiomeMapping;
    private static volatile MethodHandle structuresGuessConfiguration;

    // Task 13: reach attributes and interaction hooks
    private static volatile Attribute blockReachAttribute;
    private static volatile Attribute entityReachAttribute;
    private static volatile MethodHandle forgeHooksOnInteractEntityAt;
    private static volatile MethodHandle forgeHooksOnLeftClickBlock;

    // Task 38 (Q1106): Ingredient#fromNetwork Fabric/Forge custom ingredient dispatch
    private static volatile Boolean fabricRecipeApiLoaded;
    private static volatile MethodHandle fabricCustomIngredientSerializerGet;
    private static volatile Map<?, ?> forgeIngredientSerializers;
    private static volatile MethodHandle forgeCraftingHelperGetIngredientFromNetwork;

    // Task 38 (Q0535): fabric-resource-conditions-api-v1 sync reload ThreadLocal preservation
    private static volatile Boolean fabricResourceConditionsLoaded;
    private static volatile ThreadLocal<Object> fabricConditionCurrentRegistries;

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

    // -------------------------------------------------------------------------
    // Task 13: Forge reach attributes and interaction hooks
    // -------------------------------------------------------------------------
    private static Attribute loadForgeAttribute(String fieldName) {
        try {
            Class<?> forgeMod = Class.forName("net.minecraftforge.common.ForgeMod");
            Object registryObject = forgeMod.getField(fieldName).get(null);
            Object value = registryObject.getClass().getMethod("get").invoke(registryObject);
            if (!(value instanceof Attribute attribute)) {
                throw new IllegalStateException("ForgeMod." + fieldName + " did not supply an Attribute: " + value);
            }
            return attribute;
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    public static Attribute blockReachAttribute() {
        Attribute attribute = blockReachAttribute;
        if (attribute == null) {
            attribute = loadForgeAttribute("BLOCK_REACH");
            blockReachAttribute = attribute;
        }
        return attribute;
    }

    public static Attribute entityReachAttribute() {
        Attribute attribute = entityReachAttribute;
        if (attribute == null) {
            attribute = loadForgeAttribute("ENTITY_REACH");
            entityReachAttribute = attribute;
        }
        return attribute;
    }

    public static double blockReachAttributeValue(Player player) {
        return player.getAttributeValue(blockReachAttribute());
    }

    public static double entityReachAttributeValue(Player player) {
        return player.getAttributeValue(entityReachAttribute());
    }

    public static double blockReachValue(Player player, boolean creative) {
        double reach = blockReachAttributeValue(player);
        return reach == 0.0D ? 0.0D : reach + (creative ? 0.5D : 0.0D);
    }

    public static double entityReachValue(Player player) {
        double reach = entityReachAttributeValue(player);
        return reach == 0.0D ? 0.0D : reach + (player.isCreative() ? 3.0D : 0.0D);
    }

    public static float composeClientBlockReach(float modifiedVanillaReach, Player player, boolean creative) {
        double vanillaReach = creative ? 5.0D : 4.5D;
        double forgeReach = blockReachValue(player, creative);
        if ((double) modifiedVanillaReach == vanillaReach) {
            return (float) forgeReach;
        }
        return (float) (forgeReach * ((double) modifiedVanillaReach / vanillaReach));
    }

    public static boolean withinBlockEntityDistance(BlockEntity blockEntity, Player player, double distance) {
        Level level = blockEntity.getLevel();
        BlockPos pos = blockEntity.getBlockPos();
        if (level == null || level.getBlockEntity(pos) != blockEntity) {
            return false;
        }
        return player.distanceToSqr(pos.getX() + 0.5D, pos.getY() + 0.5D, pos.getZ() + 0.5D) <= distance * distance;
    }

    public static boolean containerStillValidResult(boolean vanillaOverloadResult, BlockEntity blockEntity, Player player) {
        boolean unmodifiedVanilla = withinBlockEntityDistance(blockEntity, player, 8.0D);
        if (vanillaOverloadResult != unmodifiedVanilla) {
            return vanillaOverloadResult;
        }
        return withinBlockEntityDistance(blockEntity, player, blockReachAttributeValue(player) + 3.5D);
    }

    public static double scaleBlockReachSquared(double original, Player player, double padding) {
        double reach = blockReachAttributeValue(player) + padding;
        double ratio = (reach * reach) / 36.0D;
        return ratio == 1.0D ? original : original * ratio;
    }

    public static double scaleEntityReachSquared(double original, Player player, double padding) {
        double reach = entityReachAttributeValue(player) + padding;
        double ratio = (reach * reach) / 36.0D;
        return ratio == 1.0D ? original : original * ratio;
    }

    public static double entityReachDistanceSqr(AABB boundingBox, Vec3 eyePos, Entity entity, double vanillaResult) {
        float pickRadius = entity.getPickRadius();
        if (pickRadius == 0.0F) {
            return vanillaResult;
        }
        return boundingBox.inflate(pickRadius).distanceToSqr(eyePos);
    }

    public static InteractionResult onInteractEntityAt(Player player, Entity entity, Vec3 localPos, InteractionHand hand) {
        try {
            MethodHandle mh = forgeHooksOnInteractEntityAt;
            if (mh == null) {
                Class<?> cls = Class.forName("net.minecraftforge.common.ForgeHooks");
                mh = MethodHandles.publicLookup().findStatic(
                        cls, "onInteractEntityAt",
                        MethodType.methodType(InteractionResult.class, Player.class, Entity.class, Vec3.class, InteractionHand.class));
                forgeHooksOnInteractEntityAt = mh;
            }
            return (InteractionResult) mh.invokeExact(player, entity, localPos, hand);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    public static Object onLeftClickBlock(Player player, BlockPos pos, Direction face, ServerboundPlayerActionPacket.Action action) {
        try {
            MethodHandle mh = forgeHooksOnLeftClickBlock;
            if (mh == null) {
                Class<?> cls = Class.forName("net.minecraftforge.common.ForgeHooks");
                Class<?> eventType = Class.forName("net.minecraftforge.event.entity.player.PlayerInteractEvent$LeftClickBlock");
                mh = MethodHandles.publicLookup().findStatic(
                        cls, "onLeftClickBlock",
                        MethodType.methodType(eventType, Player.class, BlockPos.class, Direction.class, ServerboundPlayerActionPacket.Action.class))
                        .asType(MethodType.methodType(Object.class, Player.class, BlockPos.class, Direction.class, ServerboundPlayerActionPacket.Action.class));
                forgeHooksOnLeftClickBlock = mh;
            }
            return mh.invokeExact(player, pos, face, action);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    private static Object invokeEventMethod(Object event, String methodName) {
        try {
            return event.getClass().getMethod(methodName).invoke(event);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    public static boolean leftClickEventIsCanceled(Object event) {
        return (Boolean) invokeEventMethod(event, "isCanceled");
    }

    public static boolean leftClickEventResultIsDeny(Object event) {
        Object result = invokeEventMethod(event, "getResult");
        return result instanceof Enum<?> enumResult && "DENY".equals(enumResult.name());
    }

    public static boolean leftClickEventUseBlockIsDeny(Object event) {
        Object result = invokeEventMethod(event, "getUseBlock");
        return result instanceof Enum<?> enumResult && "DENY".equals(enumResult.name());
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

    // -------------------------------------------------------------------------
    // Group 4: ServerPlayerGameMode#destroyBlock
    // -------------------------------------------------------------------------
    public static int onBlockBreakEvent(Level level, GameType gameType, ServerPlayer player, BlockPos pos) {
        try {
            MethodHandle mh = forgeHooksOnBlockBreakEvent;
            if (mh == null) {
                Class<?> cls = Class.forName("net.minecraftforge.common.ForgeHooks");
                mh = MethodHandles.publicLookup().findStatic(
                        cls, "onBlockBreakEvent",
                        MethodType.methodType(int.class, Level.class, GameType.class, ServerPlayer.class, BlockPos.class));
                forgeHooksOnBlockBreakEvent = mh;
            }
            return (int) mh.invokeExact(level, gameType, player, pos);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    public static boolean onBlockStartBreak(ItemStack stack, BlockPos pos, Player player) {
        try {
            MethodHandle mh = itemStackOnBlockStartBreak;
            if (mh == null) {
                mh = MethodHandles.publicLookup().findVirtual(
                        ItemStack.class, "onBlockStartBreak",
                        MethodType.methodType(boolean.class, BlockPos.class, Player.class));
                itemStackOnBlockStartBreak = mh;
            }
            return (boolean) mh.invokeExact(stack, pos, player);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    public static boolean canHarvestBlock(BlockState state, BlockGetter level, BlockPos pos, Player player) {
        try {
            MethodHandle mh = blockStateCanHarvestBlock;
            if (mh == null) {
                mh = MethodHandles.publicLookup().findVirtual(
                        BlockState.class, "canHarvestBlock",
                        MethodType.methodType(boolean.class, BlockGetter.class, BlockPos.class, Player.class));
                blockStateCanHarvestBlock = mh;
            }
            return (boolean) mh.invokeExact(state, level, pos, player);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    public static void onPlayerDestroyItem(Player player, ItemStack original, InteractionHand hand) {
        try {
            MethodHandle mh = forgeEventOnPlayerDestroyItem;
            if (mh == null) {
                Class<?> cls = Class.forName("net.minecraftforge.event.ForgeEventFactory");
                mh = MethodHandles.publicLookup().findStatic(
                        cls, "onPlayerDestroyItem",
                        MethodType.methodType(void.class, Player.class, ItemStack.class, InteractionHand.class));
                forgeEventOnPlayerDestroyItem = mh;
            }
            mh.invokeExact(player, original, hand);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    public static boolean serverPlayerGameModeRemoveBlock(ServerPlayerGameMode gameMode, BlockPos pos, boolean canHarvest) {
        try {
            MethodHandle mh = gameModeRemoveBlock;
            if (mh == null) {
                Method m = ServerPlayerGameMode.class.getDeclaredMethod("removeBlock", BlockPos.class, boolean.class);
                m.setAccessible(true);
                mh = MethodHandles.lookup().unreflect(m);
                gameModeRemoveBlock = mh;
            }
            return (boolean) mh.invokeExact(gameMode, pos, canHarvest);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    // -------------------------------------------------------------------------
    // Group 4: ServerPlayer#startSleepInBed, Player#tick, LivingEntity sleep
    // -------------------------------------------------------------------------
    public static void ensureSleepTimeBridgeRegistered() {
        if (SLEEP_TIME_BRIDGE_REGISTERED.compareAndSet(false, true)) {
            EntitySleepEvents.ALLOW_SLEEP_TIME.register((player, sleepingPos, vanillaResult) -> {
                Boolean forgeOverride = FORGE_ALLOW_SLEEP_TIME.get();
                if (forgeOverride == null) {
                    return InteractionResult.PASS;
                }
                return forgeOverride ? InteractionResult.SUCCESS : InteractionResult.FAIL;
            });
        }
    }

    public static @Nullable Player.BedSleepingProblem onPlayerSleepInBed(Player player, Optional<BlockPos> pos) {
        try {
            MethodHandle mh = forgeEventOnPlayerSleepInBed;
            if (mh == null) {
                Class<?> cls = Class.forName("net.minecraftforge.event.ForgeEventFactory");
                mh = MethodHandles.publicLookup().findStatic(
                        cls, "onPlayerSleepInBed",
                        MethodType.methodType(Player.BedSleepingProblem.class, Player.class, Optional.class));
                forgeEventOnPlayerSleepInBed = mh;
            }
            return (Player.BedSleepingProblem) mh.invokeExact(player, pos);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    public static void pushSleepingTimeCheck(Player player, Optional<BlockPos> sleepingLocation) {
        ensureSleepTimeBridgeRegistered();
        try {
            MethodHandle ctor = sleepingTimeEventCtor;
            if (ctor == null) {
                Class<?> evtCls = Class.forName("net.minecraftforge.event.entity.player.SleepingTimeCheckEvent");
                Class<?> eventBaseCls = Class.forName("net.minecraftforge.eventbus.api.Event");
                Class<?> resultCls = Class.forName("net.minecraftforge.eventbus.api.Event$Result");
                Class<?> busCls = Class.forName("net.minecraftforge.eventbus.api.IEventBus");
                Class<?> mfCls = Class.forName("net.minecraftforge.common.MinecraftForge");

                MethodHandles.Lookup lookup = MethodHandles.publicLookup();
                ctor = lookup.findConstructor(evtCls, MethodType.methodType(void.class, Player.class, Optional.class))
                        .asType(MethodType.methodType(Object.class, Player.class, Optional.class));
                Object bus = mfCls.getField("EVENT_BUS").get(null);
                MethodHandle post = lookup.findVirtual(busCls, "post", MethodType.methodType(boolean.class, eventBaseCls))
                        .asType(MethodType.methodType(boolean.class, Object.class, Object.class));
                MethodHandle getRes = lookup.findVirtual(eventBaseCls, "getResult", MethodType.methodType(resultCls))
                        .asType(MethodType.methodType(Object.class, Object.class));

                forgeResultAllow = resultCls.getField("ALLOW").get(null);
                forgeResultDeny = resultCls.getField("DENY").get(null);
                forgeEventBusInstance = bus;
                forgeEventBusPost = post;
                forgeEventGetResult = getRes;
                sleepingTimeEventCtor = ctor;
            }
            Object evt = ctor.invokeExact(player, sleepingLocation);
            boolean ignored = (boolean) forgeEventBusPost.invokeExact(forgeEventBusInstance, evt);
            Object res = forgeEventGetResult.invokeExact(evt);
            if (res == forgeResultAllow) {
                FORGE_ALLOW_SLEEP_TIME.set(Boolean.TRUE);
            } else if (res == forgeResultDeny) {
                FORGE_ALLOW_SLEEP_TIME.set(Boolean.FALSE);
            } else {
                FORGE_ALLOW_SLEEP_TIME.remove();
            }
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    public static void clearSleepingTimeCheck() {
        FORGE_ALLOW_SLEEP_TIME.remove();
    }

    public static void onPlayerPreTick(Player player) {
        try {
            MethodHandle mh = forgeEventOnPlayerPreTick;
            if (mh == null) {
                Class<?> cls = Class.forName("net.minecraftforge.event.ForgeEventFactory");
                mh = MethodHandles.publicLookup().findStatic(
                        cls, "onPlayerPreTick", MethodType.methodType(void.class, Player.class));
                forgeEventOnPlayerPreTick = mh;
            }
            mh.invokeExact(player);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    public static void onPlayerPostTick(Player player) {
        try {
            MethodHandle mh = forgeEventOnPlayerPostTick;
            if (mh == null) {
                Class<?> cls = Class.forName("net.minecraftforge.event.ForgeEventFactory");
                mh = MethodHandles.publicLookup().findStatic(
                        cls, "onPlayerPostTick", MethodType.methodType(void.class, Player.class));
                forgeEventOnPlayerPostTick = mh;
            }
            mh.invokeExact(player);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    public static boolean isBed(BlockState state, BlockGetter level, BlockPos pos, LivingEntity sleeper) {
        try {
            MethodHandle mh = blockStateIsBed;
            if (mh == null) {
                mh = MethodHandles.publicLookup().findVirtual(
                        BlockState.class, "isBed",
                        MethodType.methodType(boolean.class, BlockGetter.class, BlockPos.class, LivingEntity.class));
                blockStateIsBed = mh;
            }
            return (boolean) mh.invokeExact(state, level, pos, sleeper);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    public static Direction getBedDirection(BlockState state, LevelReader level, BlockPos pos) {
        try {
            MethodHandle mh = blockStateGetBedDirection;
            if (mh == null) {
                mh = MethodHandles.publicLookup().findVirtual(
                        BlockState.class, "getBedDirection",
                        MethodType.methodType(Direction.class, LevelReader.class, BlockPos.class));
                blockStateGetBedDirection = mh;
            }
            return (Direction) mh.invokeExact(state, level, pos);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    public static void setBedOccupied(BlockState state, Level level, BlockPos pos, LivingEntity sleeper, boolean occupied) {
        try {
            MethodHandle mh = blockStateSetBedOccupied;
            if (mh == null) {
                mh = MethodHandles.publicLookup().findVirtual(
                        BlockState.class, "setBedOccupied",
                        MethodType.methodType(void.class, Level.class, BlockPos.class, LivingEntity.class, boolean.class));
                blockStateSetBedOccupied = mh;
            }
            mh.invokeExact(state, level, pos, sleeper, occupied);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    // -------------------------------------------------------------------------
    // Group 4: Entity#changeDimension
    // -------------------------------------------------------------------------
    public static boolean hasFabricCustomTeleportTarget(Entity entity) {
        try {
            if (entity instanceof ServerPlayer sp) {
                MethodHandle spMh = serverPlayerCustomTeleportTargetGetter;
                if (spMh == null) {
                    Field f = ServerPlayer.class.getDeclaredField("customTeleportTarget");
                    f.setAccessible(true);
                    spMh = MethodHandles.lookup().unreflectGetter(f);
                    serverPlayerCustomTeleportTargetGetter = spMh;
                }
                if ((PortalInfo) spMh.invokeExact(sp) != null) {
                    return true;
                }
            }
            MethodHandle mh = entityCustomTeleportTargetGetter;
            if (mh == null) {
                Field f = Entity.class.getDeclaredField("customTeleportTarget");
                f.setAccessible(true);
                mh = MethodHandles.lookup().unreflectGetter(f);
                entityCustomTeleportTargetGetter = mh;
            }
            return (PortalInfo) mh.invokeExact(entity) != null;
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    public static boolean onTravelToDimension(Entity entity, ResourceKey<Level> dimension) {
        try {
            MethodHandle mh = forgeHooksOnTravelToDimension;
            if (mh == null) {
                Class<?> cls = Class.forName("net.minecraftforge.common.ForgeHooks");
                mh = MethodHandles.publicLookup().findStatic(
                        cls, "onTravelToDimension",
                        MethodType.methodType(boolean.class, Entity.class, ResourceKey.class));
                forgeHooksOnTravelToDimension = mh;
            }
            return (boolean) mh.invokeExact(entity, dimension);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    public static @Nullable Entity entityChangeDimensionForge(Entity entity, ServerLevel destination) {
        try {
            MethodHandle mh = entityChangeDimension2;
            if (mh == null) {
                Class<?> teleporterCls = Class.forName("net.minecraftforge.common.util.ITeleporter");
                mh = MethodHandles.publicLookup().findVirtual(
                                Entity.class, "changeDimension",
                                MethodType.methodType(Entity.class, ServerLevel.class, teleporterCls))
                        .asType(MethodType.methodType(Entity.class, Entity.class, ServerLevel.class, Object.class));
                entityChangeDimension2 = mh;
            }
            return (Entity) mh.invokeExact(entity, destination, (Object) destination.getPortalForcer());
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    // -------------------------------------------------------------------------
    // Group 4: BucketItem#playEmptySound
    // -------------------------------------------------------------------------
    public static Fluid getBucketFluid(BucketItem bucket) {
        try {
            MethodHandle mh = bucketItemGetFluid;
            if (mh == null) {
                mh = MethodHandles.publicLookup().findVirtual(
                        BucketItem.class, "getFluid", MethodType.methodType(Fluid.class));
                bucketItemGetFluid = mh;
            }
            return (Fluid) mh.invokeExact(bucket);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    public static @Nullable SoundEvent getFluidBucketEmptySound(
            Fluid fluid, @Nullable Player player, BlockGetter level, BlockPos pos) {
        try {
            MethodHandle getType = fluidGetFluidType;
            if (getType == null) {
                Class<?> fluidTypeCls = Class.forName("net.minecraftforge.fluids.FluidType");
                Class<?> soundActionCls = Class.forName("net.minecraftforge.common.SoundAction");
                Class<?> soundActionsCls = Class.forName("net.minecraftforge.common.SoundActions");
                MethodHandles.Lookup lookup = MethodHandles.publicLookup();
                getType = lookup.findVirtual(Fluid.class, "getFluidType", MethodType.methodType(fluidTypeCls))
                        .asType(MethodType.methodType(Object.class, Fluid.class));
                MethodHandle getSound = lookup.findVirtual(
                                fluidTypeCls, "getSound",
                                MethodType.methodType(SoundEvent.class, Player.class, BlockGetter.class, BlockPos.class, soundActionCls))
                        .asType(MethodType.methodType(SoundEvent.class, Object.class, Player.class, BlockGetter.class, BlockPos.class, Object.class));
                soundActionBucketEmpty = soundActionsCls.getField("BUCKET_EMPTY").get(null);
                fluidTypeGetSound = getSound;
                fluidGetFluidType = getType;
            }
            Object fluidType = getType.invokeExact(fluid);
            if (fluidType == null) {
                return null;
            }
            return (SoundEvent) fluidTypeGetSound.invokeExact(fluidType, player, level, pos, soundActionBucketEmpty);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    // -------------------------------------------------------------------------
    // Group 4: ItemStack#getAttributeModifiers & isCorrectToolForDrops
    // -------------------------------------------------------------------------
    @SuppressWarnings("unchecked")
    public static Multimap<Attribute, AttributeModifier> getForgeItemAttributeModifiers(
            Item item, EquipmentSlot slot, ItemStack stack) {
        try {
            MethodHandle mh = itemGetForgeAttributeModifiers;
            if (mh == null) {
                mh = MethodHandles.publicLookup().findVirtual(
                        Item.class, "getAttributeModifiers",
                        MethodType.methodType(Multimap.class, EquipmentSlot.class, ItemStack.class));
                itemGetForgeAttributeModifiers = mh;
            }
            return (Multimap<Attribute, AttributeModifier>) mh.invokeExact(item, slot, stack);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    @SuppressWarnings("unchecked")
    public static Multimap<Attribute, AttributeModifier> fireForgeItemAttributeModifiersEvent(
            ItemStack stack, EquipmentSlot slot, Multimap<Attribute, AttributeModifier> map) {
        try {
            MethodHandle mh = forgeHooksGetAttributeModifiers;
            if (mh == null) {
                Class<?> cls = Class.forName("net.minecraftforge.common.ForgeHooks");
                mh = MethodHandles.publicLookup().findStatic(
                        cls, "getAttributeModifiers",
                        MethodType.methodType(Multimap.class, ItemStack.class, EquipmentSlot.class, Multimap.class));
                forgeHooksGetAttributeModifiers = mh;
            }
            return (Multimap<Attribute, AttributeModifier>) mh.invokeExact(stack, slot, map);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    public static boolean isForgeCorrectToolForDrops(Item item, ItemStack stack, BlockState state) {
        try {
            MethodHandle mh = itemIsForgeCorrectToolForDrops;
            if (mh == null) {
                mh = MethodHandles.publicLookup().findVirtual(
                        Item.class, "isCorrectToolForDrops",
                        MethodType.methodType(boolean.class, ItemStack.class, BlockState.class));
                itemIsForgeCorrectToolForDrops = mh;
            }
            return (boolean) mh.invokeExact(item, stack, state);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    // -------------------------------------------------------------------------
    // Group 4: StructuresBecomeConfiguredFix#findUpdatedStructureType
    // -------------------------------------------------------------------------
    @SuppressWarnings("unchecked")
    public static @Nullable Dynamic<?> resolveForgeStructureConversion(
            StructuresBecomeConfiguredFix fix,
            String structureId,
            Dynamic<?> secondDynamic,
            Dynamic<?> chunkDynamic) {
        try {
            MethodHandle getConv = forgeHooksGetStructureConversion;
            if (getConv == null) {
                Class<?> forgeHooksCls = Class.forName("net.minecraftforge.common.ForgeHooks");
                Method getConvMethod = forgeHooksCls.getMethod("getStructureConversion", String.class);
                Class<?> conversionCls = getConvMethod.getReturnType();
                MethodHandles.Lookup lookup = MethodHandles.lookup();

                MethodHandle fallbackMh = null;
                MethodHandle biomeMapMh = null;
                for (RecordComponent rc : conversionCls.getRecordComponents()) {
                    Method acc = rc.getAccessor();
                    acc.setAccessible(true);
                    if (rc.getType() == String.class) {
                        fallbackMh = lookup.unreflect(acc).asType(MethodType.methodType(String.class, Object.class));
                    } else if (Map.class.isAssignableFrom(rc.getType())) {
                        biomeMapMh = lookup.unreflect(acc).asType(MethodType.methodType(Map.class, Object.class));
                    }
                }
                if (fallbackMh == null || biomeMapMh == null) {
                    throw new IllegalStateException("Failed to inspect StructuresBecomeConfiguredFix$Conversion record components");
                }

                Method guessMethod = null;
                for (Method m : StructuresBecomeConfiguredFix.class.getDeclaredMethods()) {
                    Class<?>[] params = m.getParameterTypes();
                    if (params.length == 2
                            && params[0] == Dynamic.class
                            && params[1] == conversionCls
                            && m.getReturnType() == Optional.class) {
                        guessMethod = m;
                        break;
                    }
                }
                if (guessMethod == null) {
                    throw new IllegalStateException("Failed to locate StructuresBecomeConfiguredFix#guessConfiguration");
                }
                guessMethod.setAccessible(true);
                MethodHandle guessMh = lookup.unreflect(guessMethod)
                        .asType(MethodType.methodType(Optional.class, StructuresBecomeConfiguredFix.class, Dynamic.class, Object.class));

                conversionGetFallback = fallbackMh;
                conversionGetBiomeMapping = biomeMapMh;
                structuresGuessConfiguration = guessMh;
                getConv = MethodHandles.publicLookup().unreflect(getConvMethod)
                        .asType(MethodType.methodType(Object.class, String.class));
                forgeHooksGetStructureConversion = getConv;
            }
            Object conversion = getConv.invokeExact(structureId);
            if (conversion == null) {
                return null;
            }
            String result = (String) conversionGetFallback.invokeExact(conversion);
            Map<?, ?> biomeMapping = (Map<?, ?>) conversionGetBiomeMapping.invokeExact(conversion);
            if (biomeMapping != null && !biomeMapping.isEmpty()) {
                Optional<String> guessed = (Optional<String>) structuresGuessConfiguration.invokeExact(fix, chunkDynamic, conversion);
                if (guessed.isPresent()) {
                    result = guessed.get();
                }
            }
            return secondDynamic.createString(result);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    public static boolean checkStructureNamespace(String structureId) {
        try {
            MethodHandle mh = forgeHooksCheckStructureNamespace;
            if (mh == null) {
                Class<?> cls = Class.forName("net.minecraftforge.common.ForgeHooks");
                mh = MethodHandles.publicLookup().findStatic(
                        cls, "checkStructureNamespace",
                        MethodType.methodType(boolean.class, String.class));
                forgeHooksCheckStructureNamespace = mh;
            }
            return (boolean) mh.invokeExact(structureId);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    // -------------------------------------------------------------------------
    // Task 38 (Q1106): Ingredient#fromNetwork Fabric/Forge dispatch
    // -------------------------------------------------------------------------
    public static boolean hasFabricCustomIngredientSerializer(ResourceLocation type) {
        Boolean loaded = fabricRecipeApiLoaded;
        if (loaded == null) {
            loaded = FabricLoader.getInstance().isModLoaded("fabric-recipe-api-v1");
            fabricRecipeApiLoaded = loaded;
        }
        if (!loaded) {
            return false;
        }
        try {
            MethodHandle mh = fabricCustomIngredientSerializerGet;
            if (mh == null) {
                Class<?> cls = Class.forName("net.fabricmc.fabric.api.recipe.v1.ingredient.CustomIngredientSerializer");
                mh = MethodHandles.publicLookup().findStatic(
                                cls, "get", MethodType.methodType(cls, ResourceLocation.class))
                        .asType(MethodType.methodType(Object.class, ResourceLocation.class));
                fabricCustomIngredientSerializerGet = mh;
            }
            return mh.invokeExact(type) != null;
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    public static boolean hasForgeIngredientSerializer(ResourceLocation type) {
        try {
            Map<?, ?> map = forgeIngredientSerializers;
            if (map == null) {
                Class<?> cls = Class.forName("net.minecraftforge.common.crafting.CraftingHelper");
                Field f = cls.getDeclaredField("ingredients");
                f.setAccessible(true);
                map = (Map<?, ?>) f.get(null);
                forgeIngredientSerializers = map;
            }
            return map != null && map.containsKey(type);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    public static Ingredient getForgeIngredientFromNetwork(ResourceLocation type, FriendlyByteBuf buf) {
        try {
            MethodHandle mh = forgeCraftingHelperGetIngredientFromNetwork;
            if (mh == null) {
                Class<?> cls = Class.forName("net.minecraftforge.common.crafting.CraftingHelper");
                mh = MethodHandles.publicLookup().findStatic(
                        cls, "getIngredient",
                        MethodType.methodType(Ingredient.class, ResourceLocation.class, FriendlyByteBuf.class));
                forgeCraftingHelperGetIngredientFromNetwork = mh;
            }
            return (Ingredient) mh.invokeExact(type, buf);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    // -------------------------------------------------------------------------
    // Task 38 (Q0535): Preserve Fabric resource condition registries on sync reload
    // -------------------------------------------------------------------------
    @SuppressWarnings("unchecked")
    public static Runnable wrapLootParsePreservingFabricRegistries(Runnable task) {
        Boolean loaded = fabricResourceConditionsLoaded;
        if (loaded == null) {
            loaded = FabricLoader.getInstance().isModLoaded("fabric-resource-conditions-api-v1");
            fabricResourceConditionsLoaded = loaded;
        }
        if (!loaded) {
            return task;
        }
        return () -> {
            ThreadLocal<Object> tl = fabricConditionCurrentRegistries;
            if (tl == null) {
                try {
                    Class<?> cls = Class.forName("net.fabricmc.fabric.impl.resource.conditions.ResourceConditionsImpl");
                    Field f = cls.getField("CURRENT_REGISTRIES");
                    tl = (ThreadLocal<Object>) f.get(null);
                    fabricConditionCurrentRegistries = tl;
                } catch (Throwable t) {
                    throw unwrap(t);
                }
            }
            Object prev = tl.get();
            if (prev == null) {
                task.run();
                return;
            }
            tl.remove();
            try {
                task.run();
            } finally {
                tl.set(prev);
            }
        };
    }
}
