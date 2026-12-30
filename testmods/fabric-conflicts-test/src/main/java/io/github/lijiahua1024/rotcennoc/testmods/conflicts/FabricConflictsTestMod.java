package io.github.lijiahua1024.rotcennoc.testmods.conflicts;

import com.google.common.collect.ImmutableMultimap;
import com.google.common.collect.Multimap;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.mojang.authlib.GameProfile;
import com.mojang.datafixers.DSL;
import com.mojang.datafixers.DataFixer;
import com.mojang.datafixers.DataFixerBuilder;
import com.mojang.datafixers.schemas.Schema;
import com.mojang.datafixers.types.templates.TypeTemplate;
import com.mojang.datafixers.util.Either;
import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.Dynamic;
import com.mojang.serialization.JsonOps;
import com.mojang.serialization.Lifecycle;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.fabric.api.dimension.v1.FabricDimensions;
import net.fabricmc.fabric.api.entity.event.v1.EntitySleepEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerBlockEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.item.v1.ModifyItemAttributeModifiersCallback;
import net.fabricmc.fabric.api.loot.v2.FabricLootTableBuilder;
import net.fabricmc.fabric.api.loot.v2.LootTableEvents;
import net.fabricmc.fabric.api.registry.FabricBrewingRecipeRegistry;
import net.fabricmc.fabric.api.registry.FuelRegistry;
import net.fabricmc.fabric.api.tag.v1.FabricTagFile;
import net.fabricmc.fabric.api.transfer.v1.fluid.FluidVariant;
import net.fabricmc.fabric.api.transfer.v1.fluid.FluidVariantAttributeHandler;
import net.fabricmc.fabric.api.transfer.v1.fluid.FluidVariantAttributes;
import net.fabricmc.fabric.api.transfer.v1.item.InventoryStorage;
import net.fabricmc.fabric.api.transfer.v1.item.ItemStorage;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderSet;
import net.minecraft.core.NonNullList;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.RegistryCodecs;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.tags.TagEntry;
import net.minecraft.tags.TagFile;
import net.minecraft.tags.TagKey;
import net.minecraft.util.Unit;
import net.minecraft.util.datafix.fixes.References;
import net.minecraft.util.datafix.fixes.StructuresBecomeConfiguredFix;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BucketItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionUtils;
import net.minecraft.world.item.alchemy.Potions;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BrewingStandBlockEntity;
import net.minecraft.world.level.block.entity.FurnaceBlockEntity;
import net.minecraft.world.level.block.entity.HopperBlockEntity;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.material.FlowingFluid;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.portal.PortalInfo;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.LootPool;
import net.minecraft.world.level.storage.loot.LootTable;
import net.minecraft.world.level.storage.loot.entries.LootItem;
import net.minecraft.world.level.storage.loot.functions.SetItemCountFunction;
import net.minecraft.world.level.storage.loot.parameters.LootContextParamSets;
import net.minecraft.world.level.storage.loot.providers.number.ConstantValue;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

/**
 * Fabric-side test mod for Task 11 Item 2 (28 server-side Fabric API conflict methods).
 * Activated via -Dartynis.conflicts.out=<path> and -Dartynis.conflicts.groups=g1,...
 * Records deterministic observations matching Pure Fabric ground truth; stripping the
 * targeted Fabric API mixin injection(s) causes the corresponding group's output to differ.
 */
public final class FabricConflictsTestMod implements ModInitializer {
    public static final String MOD_ID = "artynis_fabric_conflicts";
    private static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    private static final ResourceLocation G1_MODIFY_ID = new ResourceLocation(MOD_ID, "g1/modify_target");
    private static final ResourceLocation G1_REPLACE_ID = new ResourceLocation(MOD_ID, "g1/replace_target");

    private final AtomicInteger g1ModifyCalls = new AtomicInteger(0);
    private final AtomicInteger g1ReplaceCalls = new AtomicInteger(0);
    private final AtomicInteger g1AllLoadedCalls = new AtomicInteger(0);

    private Item g3FabricFuel;
    private Item g3FabricFuelRemainder;
    private Item g3FabricBrewIngredient;
    private Block g3FabricStorageBlock;
    private final SimpleContainer g3FabricStorageInv = new SimpleContainer(1);

    private static final UUID G4_FAB_BOOST_UUID = UUID.fromString("44444444-4444-4444-8444-444444444401");
    private static final UUID G4_FAB_EVENT_UUID = UUID.fromString("44444444-4444-4444-8444-444444444402");

    private Fluid g4FabricFluid;
    private TestFabricBucketItem g4FabricBucket;
    private Item g4FabricAttrTool;
    private T27DualAttrItem t27DualAttrItem;

    private volatile BlockPos g4BreakCancelPos;
    private volatile BlockPos g4BreakAllowPos;
    private final AtomicInteger g4BreakBeforeCalls = new AtomicInteger(0);
    private final AtomicInteger g4BreakCanceledCalls = new AtomicInteger(0);
    private final AtomicInteger g4BreakAfterCalls = new AtomicInteger(0);

    private volatile BlockPos g4SleepBedPos;
    private volatile BlockPos g4CustomBedPos;
    private final AtomicInteger g4SetOccupiedCalls = new AtomicInteger(0);
    private final AtomicInteger g4StartSleepingCalls = new AtomicInteger(0);

    private volatile BlockPos g4ChunkBePos;
    private final AtomicInteger g4ChunkBeUnloadCalls = new AtomicInteger(0);

    @Override
    public void onInitialize() {
        registerGroup1Listeners();
        registerGroup3Content();
        registerGroup4ContentAndListeners();

        ServerLifecycleEvents.SERVER_STARTED.register(this::onServerStarted);
    }

    private static final class TestFabricBucketItem extends BucketItem {
        TestFabricBucketItem(Fluid fluid, Properties properties) {
            super(fluid, properties);
        }

        void triggerPlayEmptySound(@Nullable Player player, LevelAccessor level, BlockPos pos) {
            this.playEmptySound(player, level, pos);
        }
    }

    private void registerGroup4ContentAndListeners() {
        g4FabricFluid = Registry.register(
                BuiltInRegistries.FLUID,
                new ResourceLocation(MOD_ID, "g4_fabric_fluid"),
                new FlowingFluid() {
                    @Override
                    public Fluid getFlowing() {
                        return this;
                    }

                    @Override
                    public Fluid getSource() {
                        return this;
                    }

                    @Override
                    protected boolean canConvertToSource(Level level) {
                        return false;
                    }

                    @Override
                    protected void beforeDestroyingBlock(LevelAccessor level, BlockPos pos, BlockState state) {
                    }

                    @Override
                    protected int getSlopeFindDistance(LevelReader level) {
                        return 4;
                    }

                    @Override
                    protected int getDropOff(LevelReader level) {
                        return 1;
                    }

                    @Override
                    public Item getBucket() {
                        return g4FabricBucket;
                    }

                    @Override
                    protected boolean canBeReplacedWith(FluidState state, BlockGetter level, BlockPos pos, Fluid fluid, Direction dir) {
                        return false;
                    }

                    @Override
                    public int getTickDelay(LevelReader level) {
                        return 5;
                    }

                    @Override
                    protected float getExplosionResistance() {
                        return 0.0F;
                    }

                    @Override
                    protected BlockState createLegacyBlock(FluidState state) {
                        return Blocks.AIR.defaultBlockState();
                    }

                    @Override
                    public boolean isSource(FluidState state) {
                        return true;
                    }

                    @Override
                    public int getAmount(FluidState state) {
                        return 8;
                    }
                }
        );
        g4FabricBucket = Registry.register(
                BuiltInRegistries.ITEM,
                new ResourceLocation(MOD_ID, "g4_fabric_bucket"),
                new TestFabricBucketItem(g4FabricFluid, new Item.Properties().stacksTo(1))
        );
        FluidVariantAttributes.register(g4FabricFluid, new FluidVariantAttributeHandler() {
            @Override
            public Optional<SoundEvent> getEmptySound(FluidVariant variant) {
                return Optional.of(SoundEvents.ANVIL_LAND);
            }
        });

        g4FabricAttrTool = Registry.register(
                BuiltInRegistries.ITEM,
                new ResourceLocation(MOD_ID, "g4_fabric_attr_tool"),
                new Item(new Item.Properties().stacksTo(1)) {
                    @Override
                    public Multimap<Attribute, AttributeModifier> getAttributeModifiers(ItemStack stack, EquipmentSlot slot) {
                        if (slot == EquipmentSlot.MAINHAND && stack.hasTag() && stack.getTag().getBoolean("fab_boost")) {
                            return ImmutableMultimap.of(
                                    Attributes.ATTACK_DAMAGE,
                                    new AttributeModifier(G4_FAB_BOOST_UUID, "fab_boost", 4.5D, AttributeModifier.Operation.ADDITION)
                            );
                        }
                        return super.getAttributeModifiers(stack, slot);
                    }

                    @Override
                    public boolean isSuitableFor(ItemStack stack, BlockState state) {
                        return state.is(Blocks.OBSIDIAN) && stack.hasTag() && stack.getTag().getBoolean("fab_ok");
                    }
                }
        );
        ModifyItemAttributeModifiersCallback.EVENT.register((stack, slot, modifiers) -> {
            if (slot == EquipmentSlot.MAINHAND && stack.is(g4FabricAttrTool)) {
                modifiers.put(
                        Attributes.MAX_HEALTH,
                        new AttributeModifier(G4_FAB_EVENT_UUID, "fab_event_hp", 6.0D, AttributeModifier.Operation.ADDITION)
                );
            }
        });

        t27DualAttrItem = Registry.register(
                BuiltInRegistries.ITEM,
                new ResourceLocation(MOD_ID, "t27_dual_attr_item"),
                new T27DualAttrItem(new Item.Properties().stacksTo(1))
        );
        ModifyItemAttributeModifiersCallback.EVENT.register((stack, slot, modifiers) -> {
            if (slot == EquipmentSlot.MAINHAND && stack.is(t27DualAttrItem)) {
                // Keep MOD_A (in vanillaDefault) and add MOD_EXTRA (not in vanillaDefault).
                modifiers.put(Attributes.ARMOR, T27DualAttrItem.MOD_EXTRA);
            }
        });

        PlayerBlockBreakEvents.BEFORE.register((world, player, pos, state, blockEntity) -> {
            if (pos.equals(g4BreakCancelPos)) {
                g4BreakBeforeCalls.incrementAndGet();
                return false;
            }
            if (pos.equals(g4BreakAllowPos)) {
                g4BreakBeforeCalls.incrementAndGet();
                return true;
            }
            return true;
        });
        PlayerBlockBreakEvents.CANCELED.register((world, player, pos, state, blockEntity) -> {
            if (pos.equals(g4BreakCancelPos)) {
                g4BreakCanceledCalls.incrementAndGet();
            }
        });
        PlayerBlockBreakEvents.AFTER.register((world, player, pos, state, blockEntity) -> {
            if (pos.equals(g4BreakAllowPos)) {
                g4BreakAfterCalls.incrementAndGet();
            }
        });

        EntitySleepEvents.ALLOW_SLEEP_TIME.register((player, sleepingPos, vanillaResult) -> {
            if (sleepingPos.equals(g4SleepBedPos) || sleepingPos.equals(g4CustomBedPos)) {
                return InteractionResult.SUCCESS;
            }
            return InteractionResult.PASS;
        });
        EntitySleepEvents.ALLOW_SETTING_SPAWN.register((player, sleepingPos) -> !sleepingPos.equals(g4SleepBedPos));
        EntitySleepEvents.ALLOW_BED.register((entity, sleepingPos, state, vanillaResult) -> {
            if (sleepingPos.equals(g4CustomBedPos)) {
                return InteractionResult.SUCCESS;
            }
            return InteractionResult.PASS;
        });
        EntitySleepEvents.MODIFY_SLEEPING_DIRECTION.register((entity, sleepingPos, sleepingDirection) -> {
            if (sleepingPos.equals(g4CustomBedPos)) {
                return Direction.SOUTH;
            }
            return sleepingDirection;
        });
        EntitySleepEvents.SET_BED_OCCUPATION_STATE.register((entity, sleepingPos, bedState, occupied) -> {
            if (sleepingPos.equals(g4CustomBedPos) && occupied) {
                g4SetOccupiedCalls.incrementAndGet();
                return true;
            }
            return false;
        });
        EntitySleepEvents.START_SLEEPING.register((entity, sleepingPos) -> {
            if (sleepingPos.equals(g4CustomBedPos)) {
                g4StartSleepingCalls.incrementAndGet();
            }
        });

        ServerBlockEntityEvents.BLOCK_ENTITY_UNLOAD.register((blockEntity, world) -> {
            if (g4ChunkBePos != null && g4ChunkBePos.equals(blockEntity.getBlockPos())) {
                g4ChunkBeUnloadCalls.incrementAndGet();
            }
        });
    }

    private void registerGroup3Content() {
        g3FabricFuel = Registry.register(
                BuiltInRegistries.ITEM,
                new ResourceLocation(MOD_ID, "g3_fabric_fuel"),
                new Item(new Item.Properties())
        );
        FuelRegistry.INSTANCE.add(g3FabricFuel, 333);

        g3FabricFuelRemainder = Registry.register(
                BuiltInRegistries.ITEM,
                new ResourceLocation(MOD_ID, "g3_fabric_fuel_remainder"),
                new Item(new Item.Properties()) {
                    @Override
                    public ItemStack getRecipeRemainder(ItemStack stack) {
                        ItemStack rem = new ItemStack(Items.BOWL);
                        CompoundTag tag = new CompoundTag();
                        tag.putString("fabric_rem", "furnace");
                        rem.setTag(tag);
                        return rem;
                    }
                }
        );
        FuelRegistry.INSTANCE.add(g3FabricFuelRemainder, 200);

        g3FabricBrewIngredient = Registry.register(
                BuiltInRegistries.ITEM,
                new ResourceLocation(MOD_ID, "g3_fabric_brew_ingredient"),
                new Item(new Item.Properties().craftRemainder(Items.STICK)) {
                    @Override
                    public ItemStack getRecipeRemainder(ItemStack stack) {
                        ItemStack rem = new ItemStack(Items.GLASS_BOTTLE);
                        CompoundTag tag = new CompoundTag();
                        tag.putString("fabric_rem", "brewing");
                        rem.setTag(tag);
                        return rem;
                    }
                }
        );
        FabricBrewingRecipeRegistry.registerPotionRecipe(
                Potions.WATER,
                Ingredient.of(g3FabricBrewIngredient),
                Potions.NIGHT_VISION
        );

        g3FabricStorageBlock = Registry.register(
                BuiltInRegistries.BLOCK,
                new ResourceLocation(MOD_ID, "g3_fabric_storage_block"),
                new Block(BlockBehaviour.Properties.copy(Blocks.STONE))
        );
        ItemStorage.SIDED.registerForBlocks(
                (world, pos, state, blockEntity, context) ->
                        context == Direction.DOWN ? InventoryStorage.of(g3FabricStorageInv, Direction.DOWN) : null,
                g3FabricStorageBlock
        );
    }

    private void registerGroup1Listeners() {
        LootTableEvents.REPLACE.register((resourceManager, lootManager, id, original, source) -> {
            if (G1_REPLACE_ID.equals(id)) {
                g1ReplaceCalls.incrementAndGet();
                return LootTable.lootTable()
                        .withPool(LootPool.lootPool()
                                .setRolls(ConstantValue.exactly(1.0F))
                                .add(LootItem.lootTableItem(Items.GOLD_INGOT)))
                        .build();
            }
            return null;
        });

        LootTableEvents.MODIFY.register((resourceManager, lootManager, id, tableBuilder, source) -> {
            if (G1_MODIFY_ID.equals(id)) {
                g1ModifyCalls.incrementAndGet();
                tableBuilder.modifyPools(poolBuilder ->
                        poolBuilder.apply(SetItemCountFunction.setCount(ConstantValue.exactly(3.0F)).build()));
                tableBuilder.pool(LootPool.lootPool()
                        .setRolls(ConstantValue.exactly(1.0F))
                        .add(LootItem.lootTableItem(Items.DIAMOND))
                        .build());
            }
        });

        LootTableEvents.ALL_LOADED.register((resourceManager, lootManager) -> g1AllLoadedCalls.incrementAndGet());
    }

    private void onServerStarted(MinecraftServer server) {
        String outProp = System.getProperty("artynis.conflicts.out");
        if (outProp == null || outProp.isBlank()) {
            return;
        }
        String groupsProp = System.getProperty("artynis.conflicts.groups", "all");
        Set<String> groups = parseGroups(groupsProp);

        JsonObject root = new JsonObject();
        try {
            if (groups.contains("all") || groups.contains("g1")) {
                root.add("g1", runGroup1LootTable(server));
            }
            if (groups.contains("all") || groups.contains("g2")) {
                root.add("g2", runGroup2TagsAndCodecs(server));
            }
            if (groups.contains("all") || groups.contains("g3")) {
                root.add("g3", runGroup3FurnaceBrewingHopper(server));
            }
            if (groups.contains("all") || groups.contains("g4")) {
                root.add("g4", runGroup4Remaining(server));
            }
            Path outPath = Path.of(outProp);
            if (outPath.getParent() != null) {
                Files.createDirectories(outPath.getParent());
            }
            Files.writeString(
                    outPath,
                    new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create().toJson(root),
                    StandardCharsets.UTF_8
            );
            LOGGER.info("[CONFLICTS-FABRIC] Wrote report for groups={} -> {}", groupsProp, outPath);
        } catch (Throwable t) {
            LOGGER.error("[CONFLICTS-FABRIC] Failed executing Fabric conflicts test", t);
            try {
                JsonObject err = new JsonObject();
                err.addProperty("error", t.getClass().getName() + ": " + t.getMessage());
                Path outPath = Path.of(outProp);
                if (outPath.getParent() != null) {
                    Files.createDirectories(outPath.getParent());
                }
                Files.writeString(outPath, err.toString(), StandardCharsets.UTF_8);
            } catch (Throwable ignored) {
                // Best-effort error file write before halt
            }
        } finally {
            if ("true".equalsIgnoreCase(System.getProperty("artynis.conflicts.halt", "true"))) {
                server.halt(false);
            }
        }
    }

    private JsonObject runGroup1LootTable(MinecraftServer server) {
        JsonObject g1 = new JsonObject();
        LootParams params = new LootParams.Builder(server.overworld()).create(LootContextParamSets.EMPTY);

        LootTable modified = server.getLootData().getLootTable(G1_MODIFY_ID);
        List<String> modifiedDrops = rollSorted(modified, params, 20261228L);

        LootTable replaced = server.getLootData().getLootTable(G1_REPLACE_ID);
        List<String> replacedDrops = rollSorted(replaced, params, 20261228L);

        // Directly exercises FabricLootTableBuilder.copyOf(LootTable) -> LootTableAccessor#fabric_getPools()
        LootTable base = LootTable.lootTable()
                .withPool(LootPool.lootPool()
                        .setRolls(ConstantValue.exactly(1.0F))
                        .add(LootItem.lootTableItem(Items.COAL)))
                .build();
        LootTable copiedAndExtended = FabricLootTableBuilder.copyOf(base)
                .pool(LootPool.lootPool()
                        .setRolls(ConstantValue.exactly(1.0F))
                        .add(LootItem.lootTableItem(Items.STICK))
                        .build())
                .build();
        List<String> copyOfDrops = rollSorted(copiedAndExtended, params, 20261228L);

        g1.addProperty("modify_calls", g1ModifyCalls.get());
        g1.addProperty("replace_calls", g1ReplaceCalls.get());
        g1.addProperty("all_loaded_calls", g1AllLoadedCalls.get());
        g1.add("modified_drops", toJsonArray(modifiedDrops));
        g1.add("replaced_drops", toJsonArray(replacedDrops));
        g1.add("copy_of_drops", toJsonArray(copyOfDrops));
        g1.addProperty("ok",
                g1ModifyCalls.get() == 1
                        && g1ReplaceCalls.get() == 1
                        && g1AllLoadedCalls.get() >= 1
                        && modifiedDrops.equals(List.of("minecraft:diamond*1", "minecraft:iron_ingot*3"))
                        && replacedDrops.equals(List.of("minecraft:gold_ingot*1"))
                        && copyOfDrops.equals(List.of("minecraft:coal*1", "minecraft:stick*1"))
        );
        return g1;
    }

    private JsonObject runGroup2TagsAndCodecs(MinecraftServer server) {
        JsonObject g2 = new JsonObject();

        // 1. fabric-dimensions-v1 RegistryCodecsMixin (FailSoftMapCodec on RegistryCodecs.fullCodec)
        ResourceKey<Registry<Integer>> regKey =
                ResourceKey.createRegistryKey(new ResourceLocation(MOD_ID, "g2_test_reg"));
        Codec<Registry<Integer>> codec = RegistryCodecs.fullCodec(regKey, Lifecycle.stable(), Codec.INT);
        JsonObject regJson = new JsonObject();
        regJson.addProperty(MOD_ID + ":good", 42);
        regJson.addProperty(MOD_ID + ":bad", "not_an_int");
        DataResult<Registry<Integer>> parsed = codec.parse(JsonOps.INSTANCE, regJson);
        Registry<Integer> reg = parsed.result().orElse(null);
        List<String> regKeys = new ArrayList<>();
        int goodVal = -1;
        if (reg != null) {
            for (ResourceLocation k : reg.keySet()) {
                regKeys.add(k.toString());
            }
            Collections.sort(regKeys);
            Integer v = reg.get(new ResourceLocation(MOD_ID, "good"));
            goodVal = v == null ? -1 : v;
        }
        g2.addProperty("registry_codec_success", reg != null);
        g2.add("registry_codec_keys", toJsonArray(regKeys));
        g2.addProperty("registry_codec_good_val", goodVal);

        // 2. fabric-tag-api-v1 TagFileMixin (TagFile.CODEC "fabric:remove" + FabricTagFile#remove())
        JsonObject tfJson = new JsonObject();
        JsonArray tfVals = new JsonArray();
        tfVals.add("minecraft:stone");
        tfVals.add("minecraft:dirt");
        tfJson.add("values", tfVals);
        JsonArray tfRem = new JsonArray();
        tfRem.add("minecraft:dirt");
        tfJson.add("fabric:remove", tfRem);
        TagFile tf = TagFile.CODEC.parse(JsonOps.INSTANCE, tfJson)
                .getOrThrow(false, msg -> { throw new IllegalStateException(msg); });
        List<String> tfRemoveList = new ArrayList<>();
        for (TagEntry e : ((FabricTagFile) (Object) tf).remove()) {
            tfRemoveList.add(e.toString());
        }
        g2.add("tagfile_remove", toJsonArray(tfRemoveList));

        // 3. fabric-tag-api-v1 TagGroupLoaderMixin (datapack tag JSON "remove" field)
        TagKey<Item> tagKey = TagKey.create(Registries.ITEM, new ResourceLocation(MOD_ID, "g2_removal_test"));
        List<String> resolvedTagItems = new ArrayList<>();
        server.registryAccess().registryOrThrow(Registries.ITEM).getTag(tagKey).ifPresent((HolderSet.Named<Item> set) -> {
            for (Holder<Item> h : set) {
                resolvedTagItems.add(BuiltInRegistries.ITEM.getKey(h.value()).toString());
            }
        });
        Collections.sort(resolvedTagItems);
        g2.add("datapack_tag_items", toJsonArray(resolvedTagItems));

        g2.addProperty("ok",
                reg != null
                        && regKeys.equals(List.of(MOD_ID + ":good"))
                        && goodVal == 42
                        && tfRemoveList.equals(List.of("minecraft:dirt"))
                        && resolvedTagItems.equals(List.of("minecraft:gold_ingot", "minecraft:stone"))
        );
        return g2;
    }

    private JsonObject runGroup3FurnaceBrewingHopper(MinecraftServer server) {
        JsonObject g3 = new JsonObject();
        ServerLevel level = server.overworld();
        BlockPos base = level.getSharedSpawnPos().atY(150);
        BlockPos furnacePos = base;
        BlockPos remFurnacePos = base.east(2);
        BlockPos brewPos = base.east(4);
        BlockPos hopperPos = base.east(6);
        BlockPos storagePos = hopperPos.above();

        try {
            // 1. fabric-content-registries-v0 FuelRegistry (isFuel + getBurnDuration)
            boolean fabricFuelIsFuel = AbstractFurnaceBlockEntity.isFuel(new ItemStack(g3FabricFuel));
            level.setBlock(furnacePos, Blocks.FURNACE.defaultBlockState(), 3);
            FurnaceBlockEntity fuelFurnace = (FurnaceBlockEntity) level.getBlockEntity(furnacePos);
            fuelFurnace.setItem(0, new ItemStack(Items.RAW_IRON, 1));
            fuelFurnace.setItem(1, new ItemStack(g3FabricFuel, 1));
            AbstractFurnaceBlockEntity.serverTick(level, furnacePos, level.getBlockState(furnacePos), fuelFurnace);
            int fabricFuelBurnTime = fuelFurnace.saveWithoutMetadata().getInt("BurnTime");

            // 2. fabric-item-api-v1 AbstractFurnaceBlockEntityMixin (FabricItem#getRecipeRemainder)
            level.setBlock(remFurnacePos, Blocks.FURNACE.defaultBlockState(), 3);
            FurnaceBlockEntity remFurnace = (FurnaceBlockEntity) level.getBlockEntity(remFurnacePos);
            remFurnace.setItem(0, new ItemStack(Items.RAW_IRON, 1));
            remFurnace.setItem(1, new ItemStack(g3FabricFuelRemainder, 1));
            AbstractFurnaceBlockEntity.serverTick(level, remFurnacePos, level.getBlockState(remFurnacePos), remFurnace);
            ItemStack furnaceRem = remFurnace.getItem(1).copy();
            String furnaceRemId = BuiltInRegistries.ITEM.getKey(furnaceRem.getItem()).toString();
            String furnaceRemTag = furnaceRem.hasTag() ? furnaceRem.getTag().getString("fabric_rem") : "";

            // 3. fabric-item-api-v1 BrewingStandBlockEntityMixin (FabricItem#getRecipeRemainder)
            // Note: Fabric API 0.92.13 captures getRecipeRemainder() AFTER ItemStack.shrink(1),
            // so count=2 keeps the stack non-empty and drops the remainder ItemEntity into the world.
            AABB brewBox = new AABB(brewPos).inflate(2.0);
            for (Entity e : level.getEntities((Entity) null, brewBox, ent -> ent instanceof ItemEntity)) {
                e.discard();
            }
            level.setBlock(brewPos, Blocks.BREWING_STAND.defaultBlockState(), 3);
            BrewingStandBlockEntity stand = (BrewingStandBlockEntity) level.getBlockEntity(brewPos);
            CompoundTag brewTag = new CompoundTag();
            brewTag.putShort("BrewTime", (short) 1);
            brewTag.putByte("Fuel", (byte) 20);
            stand.load(brewTag);
            stand.setItem(0, PotionUtils.setPotion(new ItemStack(Items.POTION), Potions.WATER));
            stand.setItem(3, new ItemStack(g3FabricBrewIngredient, 2));
            BrewingStandBlockEntity.serverTick(level, brewPos, level.getBlockState(brewPos), stand);
            String brewedPotion = BuiltInRegistries.POTION.getKey(PotionUtils.getPotion(stand.getItem(0))).toString();
            ItemStack brewSlot3Left = stand.getItem(3).copy();
            String brewSlot3LeftStr = BuiltInRegistries.ITEM.getKey(brewSlot3Left.getItem()) + "*" + brewSlot3Left.getCount();
            List<ItemEntity> dropped = level.getEntitiesOfClass(ItemEntity.class, brewBox);
            String brewRemId = "minecraft:air";
            String brewRemTag = "";
            if (!dropped.isEmpty()) {
                ItemStack brewRem = dropped.get(0).getItem();
                brewRemId = BuiltInRegistries.ITEM.getKey(brewRem.getItem()).toString();
                brewRemTag = brewRem.hasTag() ? brewRem.getTag().getString("fabric_rem") : "";
            }
            for (ItemEntity ie : dropped) {
                ie.discard();
            }

            // 4. fabric-transfer-api-v1 HopperBlockEntityMixin (ItemStorage.SIDED extract)
            g3FabricStorageInv.setItem(0, new ItemStack(Items.LAPIS_LAZULI, 2));
            level.setBlock(hopperPos, Blocks.HOPPER.defaultBlockState(), 3);
            level.setBlock(storagePos, g3FabricStorageBlock.defaultBlockState(), 3);
            HopperBlockEntity hopper = (HopperBlockEntity) level.getBlockEntity(hopperPos);
            boolean hopperExtracted = HopperBlockEntity.suckInItems(level, hopper);
            ItemStack hopperSlot0 = hopper.getItem(0).copy();
            ItemStack storageLeft = g3FabricStorageInv.getItem(0).copy();
            String hopperItem = BuiltInRegistries.ITEM.getKey(hopperSlot0.getItem()) + "*" + hopperSlot0.getCount();
            String storageLeftStr = BuiltInRegistries.ITEM.getKey(storageLeft.getItem()) + "*" + storageLeft.getCount();

            g3.addProperty("fabric_fuel_is_fuel", fabricFuelIsFuel);
            g3.addProperty("fabric_fuel_burn_time", fabricFuelBurnTime);
            g3.addProperty("furnace_rem_item", furnaceRemId);
            g3.addProperty("furnace_rem_tag", furnaceRemTag);
            g3.addProperty("brewed_potion", brewedPotion);
            g3.addProperty("brew_slot3_left", brewSlot3LeftStr);
            g3.addProperty("brew_rem_item", brewRemId);
            g3.addProperty("brew_rem_tag", brewRemTag);
            g3.addProperty("hopper_extracted", hopperExtracted);
            g3.addProperty("hopper_item", hopperItem);
            g3.addProperty("storage_left", storageLeftStr);
            g3.addProperty("ok",
                    fabricFuelIsFuel
                            && fabricFuelBurnTime == 333
                            && "minecraft:bowl".equals(furnaceRemId)
                            && "furnace".equals(furnaceRemTag)
                            && "minecraft:night_vision".equals(brewedPotion)
                            && (MOD_ID + ":g3_fabric_brew_ingredient*1").equals(brewSlot3LeftStr)
                            && "minecraft:glass_bottle".equals(brewRemId)
                            && "brewing".equals(brewRemTag)
                            && hopperExtracted
                            && "minecraft:lapis_lazuli*1".equals(hopperItem)
                            && "minecraft:lapis_lazuli*1".equals(storageLeftStr)
            );
        } finally {
            g3FabricStorageInv.clearContent();
            for (Entity e : level.getEntities((Entity) null, new AABB(brewPos).inflate(2.0), ent -> ent instanceof ItemEntity)) {
                e.discard();
            }
            level.setBlock(furnacePos, Blocks.AIR.defaultBlockState(), 3);
            level.setBlock(remFurnacePos, Blocks.AIR.defaultBlockState(), 3);
            level.setBlock(brewPos, Blocks.AIR.defaultBlockState(), 3);
            level.setBlock(storagePos, Blocks.AIR.defaultBlockState(), 3);
            level.setBlock(hopperPos, Blocks.AIR.defaultBlockState(), 3);
        }
        return g3;
    }

    private JsonObject runGroup4Remaining(MinecraftServer server) {
        JsonObject g4 = new JsonObject();
        ServerLevel level = server.overworld();
        ServerLevel endLevel = server.getLevel(Level.END);
        BlockPos base = level.getSharedSpawnPos().atY(150);

        BlockPos breakCancelPos = base.east(8);
        BlockPos breakAllowPos = base.east(10);
        BlockPos bedHeadPos = base.east(12);
        BlockPos bedFootPos = bedHeadPos.south();
        BlockPos customBedPos = base.east(14);
        BlockPos chunkBePos = base.east(16);

        long savedDayTime = level.getDayTime();
        List<Entity> cleanupEntities = new ArrayList<>();
        try {
            // Prepare flat floor & clear air
            for (int dx = 6; dx <= 18; dx++) {
                for (int dz = -2; dz <= 3; dz++) {
                    BlockPos floor = base.offset(dx, -1, dz);
                    level.setBlock(floor, Blocks.STONE.defaultBlockState(), 3);
                    for (int dy = 0; dy <= 3; dy++) {
                        level.setBlock(base.offset(dx, dy, dz), Blocks.AIR.defaultBlockState(), 3);
                    }
                }
            }
            for (Entity m : level.getEntities((Entity) null, new AABB(bedHeadPos).inflate(16.0), e -> e instanceof Monster)) {
                m.discard();
            }

            // 1. fabric-events-interaction-v0 ServerPlayerInteractionManagerMixin (PlayerBlockBreakEvents)
            ServerPlayer breakPlayer = new ServerPlayer(server, level,
                    new GameProfile(UUID.fromString("00000000-0000-4000-8000-000000001104"), "FabricBreakPlayer"));
            attachDummyConnection(server, breakPlayer);
            breakPlayer.gameMode.changeGameModeForPlayer(GameType.SURVIVAL);
            breakPlayer.setPos(breakCancelPos.getX() + 0.5, breakCancelPos.getY() + 1.0, breakCancelPos.getZ() + 0.5);

            g4BreakBeforeCalls.set(0);
            g4BreakCanceledCalls.set(0);
            g4BreakAfterCalls.set(0);
            g4BreakCancelPos = breakCancelPos;
            g4BreakAllowPos = breakAllowPos;

            level.setBlock(breakCancelPos, Blocks.STONE.defaultBlockState(), 3);
            level.setBlock(breakAllowPos, Blocks.STONE.defaultBlockState(), 3);
            boolean breakCanceledRes = breakPlayer.gameMode.destroyBlock(breakCancelPos);
            boolean breakAllowedRes = breakPlayer.gameMode.destroyBlock(breakAllowPos);
            String cancelBlockAfter = BuiltInRegistries.BLOCK.getKey(level.getBlockState(breakCancelPos).getBlock()).toString();
            String allowBlockAfter = BuiltInRegistries.BLOCK.getKey(level.getBlockState(breakAllowPos).getBlock()).toString();

            // 2. fabric-entity-events-v1 ServerPlayerEntityMixin, PlayerEntityMixin, LivingEntityMixin
            level.setDayTime(6000L); // daytime so only EntitySleepEvents.ALLOW_SLEEP_TIME permits sleep
            level.setBlock(bedFootPos, Blocks.RED_BED.defaultBlockState()
                    .setValue(BedBlock.FACING, Direction.NORTH)
                    .setValue(BedBlock.PART, BedPart.FOOT)
                    .setValue(BedBlock.OCCUPIED, false), 3);
            level.setBlock(bedHeadPos, Blocks.RED_BED.defaultBlockState()
                    .setValue(BedBlock.FACING, Direction.NORTH)
                    .setValue(BedBlock.PART, BedPart.HEAD)
                    .setValue(BedBlock.OCCUPIED, false), 3);
            level.setBlock(customBedPos, Blocks.OAK_PLANKS.defaultBlockState(), 3);

            g4SleepBedPos = bedHeadPos;
            g4CustomBedPos = customBedPos;
            g4SetOccupiedCalls.set(0);
            g4StartSleepingCalls.set(0);

            ServerPlayer sleepPlayer = new ServerPlayer(server, level,
                    new GameProfile(UUID.fromString("00000000-0000-4000-8000-000000001105"), "FabricSleepPlayer"));
            attachDummyConnection(server, sleepPlayer);
            sleepPlayer.gameMode.changeGameModeForPlayer(GameType.SURVIVAL);
            sleepPlayer.setPos(bedHeadPos.getX() + 0.5, bedHeadPos.getY() + 0.5, bedHeadPos.getZ() + 0.5);

            Either<Player.BedSleepingProblem, Unit> spSleepEither = sleepPlayer.startSleepInBed(bedHeadPos);
            boolean spSleptDay = spSleepEither.right().isPresent();
            boolean spSpawnBlocked = sleepPlayer.getRespawnPosition() == null;
            if (sleepPlayer.isSleeping()) {
                sleepPlayer.stopSleepInBed(true, false);
            }

            // Exercise ServerPlayerEntityMixin#redirectSleepDirection on non-BedBlock (no FACING property)
            sleepPlayer.setPos(customBedPos.getX() + 0.5, customBedPos.getY() + 0.5, customBedPos.getZ() + 0.5);
            String spCustomSleepStatus;
            try {
                Either<Player.BedSleepingProblem, Unit> spCustomEither = sleepPlayer.startSleepInBed(customBedPos);
                spCustomSleepStatus = spCustomEither.map(p -> "LEFT:" + p.name(), u -> "RIGHT:OK");
                if (sleepPlayer.isSleeping()) {
                    sleepPlayer.stopSleepInBed(true, false);
                }
            } catch (IllegalArgumentException ex) {
                spCustomSleepStatus = "THREW:" + ex.getClass().getSimpleName();
            }

            // Exercise PlayerEntityMixin#redirectDaySleepCheck during Player#tick()
            Player tickPlayer = new Player(level, bedHeadPos, 0.0F,
                    new GameProfile(UUID.fromString("00000000-0000-4000-8000-000000001106"), "FabricTickPlayer")) {
                @Override
                public boolean isSpectator() {
                    return false;
                }

                @Override
                public boolean isCreative() {
                    return false;
                }
            };
            tickPlayer.setNoGravity(true);
            tickPlayer.setPos(bedHeadPos.getX() + 0.5, bedHeadPos.getY() + 0.5, bedHeadPos.getZ() + 0.5);
            tickPlayer.startSleeping(bedHeadPos);
            tickPlayer.tick();
            boolean playerTickStayedSleeping = tickPlayer.isSleeping();

            // Exercise LivingEntityMixin#onGetSleepingDirection, modifyBedForOccupiedState, setOccupiedState, onSleep
            level.setBlock(customBedPos, Blocks.OAK_PLANKS.defaultBlockState(), 3);
            Pig sleepPig = EntityType.PIG.create(level);
            sleepPig.setPos(customBedPos.getX() + 0.5, customBedPos.getY() + 0.5, customBedPos.getZ() + 0.5);
            sleepPig.setNoAi(true);
            sleepPig.setNoGravity(true);
            level.addFreshEntity(sleepPig);
            cleanupEntities.add(sleepPig);
            sleepPig.startSleeping(customBedPos);
            Direction pigSleepDir = sleepPig.getBedOrientation();
            String pigSleepDirName = pigSleepDir == null ? "null" : pigSleepDir.getName();
            sleepPig.stopSleeping();

            // 3. fabric-dimensions-v1 EntityMixin#stopEndSpecificBehavior (FabricDimensions.teleport -> END)
            // ServerLevel.makeObsidianPlatform places obsidian at END_SPAWN_POINT.below(2) = (100, 48, 0)
            BlockPos endPlatformPos = ServerLevel.END_SPAWN_POINT.below(2);
            endLevel.getChunk(endPlatformPos.getX() >> 4, endPlatformPos.getZ() >> 4);
            endLevel.setBlock(endPlatformPos, Blocks.AIR.defaultBlockState(), 3);
            Pig dimPig = EntityType.PIG.create(level);
            dimPig.setPos(base.getX() + 0.5, base.getY() + 0.5, base.getZ() + 0.5);
            dimPig.setNoAi(true);
            dimPig.setNoGravity(true);
            level.addFreshEntity(dimPig);
            cleanupEntities.add(dimPig);

            PortalInfo customTarget = new PortalInfo(new Vec3(150.5, 80.0, 150.5), Vec3.ZERO, 0.0F, 0.0F);
            Entity movedPig = FabricDimensions.teleport(dimPig, endLevel, customTarget);
            if (movedPig != null) {
                cleanupEntities.add(movedPig);
            }
            String dimDest = movedPig == null ? "null" : movedPig.level().dimension().location().toString();
            int dimX = movedPig == null ? -1 : movedPig.getBlockX();
            int dimY = movedPig == null ? -1 : movedPig.getBlockY();
            int dimZ = movedPig == null ? -1 : movedPig.getBlockZ();
            String dimEndPlatformAfter = BuiltInRegistries.BLOCK.getKey(endLevel.getBlockState(endPlatformPos).getBlock()).toString();

            // 4. fabric-transfer-api-v1 BucketItemMixin#hookEmptyingSound
            AtomicReference<String> capturedBucketSound = new AtomicReference<>("none");
            LevelAccessor soundCaptureLevel = (LevelAccessor) Proxy.newProxyInstance(
                    LevelAccessor.class.getClassLoader(),
                    new Class<?>[]{LevelAccessor.class},
                    (proxy, method, args) -> {
                        if (args != null) {
                            for (Object arg : args) {
                                if (arg instanceof SoundEvent se) {
                                    ResourceLocation key = BuiltInRegistries.SOUND_EVENT.getKey(se);
                                    capturedBucketSound.set(key == null ? se.getLocation().toString() : key.toString());
                                    break;
                                }
                            }
                        }
                        Class<?> rt = method.getReturnType();
                        if (rt == boolean.class) return false;
                        if (rt == int.class) return 0;
                        if (rt == long.class) return 0L;
                        if (rt == float.class) return 0.0F;
                        if (rt == double.class) return 0.0D;
                        return null;
                    }
            );
            g4FabricBucket.triggerPlayEmptySound(null, soundCaptureLevel, base);

            // 5. fabric-item-api-v1 ItemStackMixin (hookGetAttributeModifiers & hookIsSuitableFor)
            ItemStack attrStack = new ItemStack(g4FabricAttrTool);
            attrStack.getOrCreateTag().putBoolean("fab_boost", true);
            attrStack.getOrCreateTag().putBoolean("fab_ok", true);
            ItemStack plainAttrStack = new ItemStack(g4FabricAttrTool);
            Multimap<Attribute, AttributeModifier> fabMods = attrStack.getAttributeModifiers(EquipmentSlot.MAINHAND);
            double fabAttrDmg = fabMods.get(Attributes.ATTACK_DAMAGE).stream().mapToDouble(AttributeModifier::getAmount).sum();
            double fabAttrHp = fabMods.get(Attributes.MAX_HEALTH).stream().mapToDouble(AttributeModifier::getAmount).sum();
            boolean fabSuitableTagged = attrStack.isCorrectToolForDrops(Blocks.OBSIDIAN.defaultBlockState());
            boolean fabSuitablePlain = plainAttrStack.isCorrectToolForDrops(Blocks.OBSIDIAN.defaultBlockState());

            // 6. fabric-item-api-v1 RecipeMixin (Recipe#getRemainingItems)
            Recipe<SimpleContainer> fabDummyRecipe = new Recipe<>() {
                @Override
                public boolean matches(SimpleContainer container, Level lvl) {
                    return false;
                }

                @Override
                public ItemStack assemble(SimpleContainer container, RegistryAccess registryAccess) {
                    return ItemStack.EMPTY;
                }

                @Override
                public boolean canCraftInDimensions(int w, int h) {
                    return true;
                }

                @Override
                public ItemStack getResultItem(RegistryAccess registryAccess) {
                    return ItemStack.EMPTY;
                }

                @Override
                public ResourceLocation getId() {
                    return new ResourceLocation(MOD_ID, "g4_dummy_recipe");
                }

                @Override
                public RecipeSerializer<?> getSerializer() {
                    return RecipeSerializer.SHAPELESS_RECIPE;
                }

                @Override
                public RecipeType<?> getType() {
                    return RecipeType.CRAFTING;
                }
            };
            SimpleContainer fabCraftInv = new SimpleContainer(2);
            fabCraftInv.setItem(0, new ItemStack(g3FabricFuelRemainder));
            fabCraftInv.setItem(1, new ItemStack(Items.WATER_BUCKET));
            NonNullList<ItemStack> fabRem = fabDummyRecipe.getRemainingItems(fabCraftInv);
            String fabRecipeRem0 = BuiltInRegistries.ITEM.getKey(fabRem.get(0).getItem()).toString();
            String fabRecipeRem0Tag = fabRem.get(0).hasTag() ? fabRem.get(0).getTag().getString("fabric_rem") : "";
            String fabRecipeRem1 = BuiltInRegistries.ITEM.getKey(fabRem.get(1).getItem()).toString();

            // 7. fabric-lifecycle-events-v1 server/WorldChunkMixin#onRemoveBlockEntity(Map, Object)
            level.setBlock(chunkBePos, Blocks.CHEST.defaultBlockState(), 3);
            LevelChunk chunk = level.getChunkAt(chunkBePos);
            BlockEntity chestBe = chunk.getBlockEntity(chunkBePos, LevelChunk.EntityCreationType.IMMEDIATE);
            g4ChunkBePos = chunkBePos;
            g4ChunkBeUnloadCalls.set(0);
            chestBe.setRemoved();
            BlockEntity afterCheck = chunk.getBlockEntity(chunkBePos, LevelChunk.EntityCreationType.CHECK);
            int chunkBeUnloadCalls = g4ChunkBeUnloadCalls.get();
            boolean chunkBeCheckNull = afterCheck == null;

            // 8. fabric-registry-sync-v0 StructuresToConfiguredStructuresFixMixin#method_41022
            String structuresFixOut = runFabricStructureFix("g4_unknown_struct");

            g4.addProperty("break_before_calls", g4BreakBeforeCalls.get());
            g4.addProperty("break_canceled_calls", g4BreakCanceledCalls.get());
            g4.addProperty("break_after_calls", g4BreakAfterCalls.get());
            g4.addProperty("break_canceled_res", breakCanceledRes);
            g4.addProperty("break_allowed_res", breakAllowedRes);
            g4.addProperty("break_cancel_block_after", cancelBlockAfter);
            g4.addProperty("break_allow_block_after", allowBlockAfter);
            g4.addProperty("sp_slept_day", spSleptDay);
            g4.addProperty("sp_spawn_blocked", spSpawnBlocked);
            g4.addProperty("sp_custom_sleep_status", spCustomSleepStatus);
            g4.addProperty("player_tick_stayed_sleeping", playerTickStayedSleeping);
            g4.addProperty("pig_sleep_dir", pigSleepDirName);
            g4.addProperty("living_set_occupied_calls", g4SetOccupiedCalls.get());
            g4.addProperty("living_start_sleeping_calls", g4StartSleepingCalls.get());
            g4.addProperty("dim_dest", dimDest);
            g4.addProperty("dim_x", dimX);
            g4.addProperty("dim_y", dimY);
            g4.addProperty("dim_z", dimZ);
            g4.addProperty("dim_end_platform_after", dimEndPlatformAfter);
            g4.addProperty("bucket_sound", capturedBucketSound.get());
            g4.addProperty("item_attr_damage", fabAttrDmg);
            g4.addProperty("item_attr_hp", fabAttrHp);
            g4.addProperty("item_suitable_tagged", fabSuitableTagged);
            g4.addProperty("item_suitable_plain", fabSuitablePlain);
            g4.addProperty("recipe_rem0_item", fabRecipeRem0);
            g4.addProperty("recipe_rem0_tag", fabRecipeRem0Tag);
            g4.addProperty("recipe_rem1_item", fabRecipeRem1);
            g4.addProperty("chunk_be_unload_calls", chunkBeUnloadCalls);
            g4.addProperty("chunk_be_check_null", chunkBeCheckNull);
            g4.addProperty("structures_fix_out", structuresFixOut);

            g4.addProperty("ok",
                    g4BreakBeforeCalls.get() == 2
                            && g4BreakCanceledCalls.get() == 1
                            && g4BreakAfterCalls.get() == 1
                            && !breakCanceledRes
                            && breakAllowedRes
                            && "minecraft:stone".equals(cancelBlockAfter)
                            && "minecraft:air".equals(allowBlockAfter)
                            && spSleptDay
                            && spSpawnBlocked
                            && "RIGHT:OK".equals(spCustomSleepStatus)
                            && playerTickStayedSleeping
                            && "south".equals(pigSleepDirName)
                            && g4SetOccupiedCalls.get() >= 1
                            && g4StartSleepingCalls.get() >= 1
                            && "minecraft:the_end".equals(dimDest)
                            && dimX == 150 && dimY == 80 && dimZ == 150
                            && "minecraft:air".equals(dimEndPlatformAfter)
                            && "minecraft:block.anvil.land".equals(capturedBucketSound.get())
                            && Math.abs(fabAttrDmg - 4.5D) < 1e-6
                            && Math.abs(fabAttrHp - 6.0D) < 1e-6
                            && fabSuitableTagged
                            && !fabSuitablePlain
                            && "minecraft:bowl".equals(fabRecipeRem0)
                            && "furnace".equals(fabRecipeRem0Tag)
                            && "minecraft:bucket".equals(fabRecipeRem1)
                            && chunkBeUnloadCalls == 1
                            && chunkBeCheckNull
                            && "g4_unknown_struct|g4_unknown_struct".equals(structuresFixOut)
            );
            if (FabricLoader.getInstance().isModLoaded("artynis_rotcennoc")) {
                T27ArtynisProbes.run(t27DualAttrItem, level, endLevel);
            }
        } finally {
            g4BreakCancelPos = null;
            g4BreakAllowPos = null;
            g4SleepBedPos = null;
            g4CustomBedPos = null;
            g4ChunkBePos = null;
            level.setDayTime(savedDayTime);
            for (Entity e : cleanupEntities) {
                if (!e.isRemoved()) {
                    e.discard();
                }
            }
            level.setBlock(breakCancelPos, Blocks.AIR.defaultBlockState(), 3);
            level.setBlock(breakAllowPos, Blocks.AIR.defaultBlockState(), 3);
            level.setBlock(bedHeadPos, Blocks.AIR.defaultBlockState(), 3);
            level.setBlock(bedFootPos, Blocks.AIR.defaultBlockState(), 3);
            level.setBlock(customBedPos, Blocks.AIR.defaultBlockState(), 3);
            level.setBlock(chunkBePos, Blocks.AIR.defaultBlockState(), 3);
        }
        return g4;
    }

    private static void attachDummyConnection(MinecraftServer server, ServerPlayer player) {
        Connection conn = new Connection(PacketFlow.SERVERBOUND) {
            @Override
            public void send(Packet<?> packet) {
            }

            @Override
            public void send(Packet<?> packet, @Nullable PacketSendListener listener) {
            }
        };
        player.connection = new ServerGamePacketListenerImpl(server, conn, player);
    }

    private static String runFabricStructureFix(String inputId) {
        DataFixerBuilder builder = new DataFixerBuilder(2);
        builder.addSchema(1, (v, p) -> new Schema(v, p) {
            @Override
            public void registerTypes(Schema schema, Map<String, Supplier<TypeTemplate>> entityTypes,
                                      Map<String, Supplier<TypeTemplate>> blockEntityTypes) {
                schema.registerType(true, References.CHUNK, DSL::remainder);
            }

            @Override
            public Map<String, Supplier<TypeTemplate>> registerEntities(Schema schema) {
                return Map.of();
            }

            @Override
            public Map<String, Supplier<TypeTemplate>> registerBlockEntities(Schema schema) {
                return Map.of();
            }
        });
        Schema s2 = builder.addSchema(2, Schema::new);
        builder.addFixer(new StructuresBecomeConfiguredFix(s2));
        DataFixer fixer = builder.buildUnoptimized();

        CompoundTag start = new CompoundTag();
        start.putString("id", inputId);
        CompoundTag starts = new CompoundTag();
        starts.put(inputId, start);
        CompoundTag structures = new CompoundTag();
        structures.put("starts", starts);
        structures.put("References", new CompoundTag());
        CompoundTag chunk = new CompoundTag();
        chunk.put("structures", structures);
        try {
            Dynamic<Tag> out = fixer.update(References.CHUNK, new Dynamic<>(NbtOps.INSTANCE, chunk), 1, 2);
            CompoundTag outChunk = (CompoundTag) out.getValue();
            CompoundTag outStarts = outChunk.getCompound("structures").getCompound("starts");
            List<String> keys = new ArrayList<>(outStarts.getAllKeys());
            Collections.sort(keys);
            if (keys.isEmpty()) {
                return "EMPTY";
            }
            String k = keys.get(0);
            String innerId = outStarts.getCompound(k).getString("id");
            return k + "|" + innerId;
        } catch (IllegalStateException ex) {
            return "THREW:" + ex.getMessage();
        }
    }

    private static List<String> rollSorted(LootTable table, LootParams params, long seed) {
        List<String> out = new ArrayList<>();
        for (ItemStack stack : table.getRandomItems(params, seed)) {
            ResourceLocation key = BuiltInRegistries.ITEM.getKey(stack.getItem());
            out.add(key + "*" + stack.getCount());
        }
        Collections.sort(out);
        return out;
    }

    private static JsonArray toJsonArray(List<String> items) {
        JsonArray arr = new JsonArray();
        for (String s : items) {
            arr.add(s);
        }
        return arr;
    }

    private static Set<String> parseGroups(String csv) {
        Set<String> out = new LinkedHashSet<>();
        Arrays.stream(csv.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .forEach(out::add);
        return out;
    }
}
