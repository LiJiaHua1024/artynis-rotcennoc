package io.github.lijiahua1024.rotcennoc.testmods.conflicts;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.JsonOps;
import com.mojang.serialization.Lifecycle;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.loot.v2.FabricLootTableBuilder;
import net.fabricmc.fabric.api.loot.v2.LootTableEvents;
import net.fabricmc.fabric.api.registry.FabricBrewingRecipeRegistry;
import net.fabricmc.fabric.api.registry.FuelRegistry;
import net.fabricmc.fabric.api.tag.v1.FabricTagFile;
import net.fabricmc.fabric.api.transfer.v1.item.InventoryStorage;
import net.fabricmc.fabric.api.transfer.v1.item.ItemStorage;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderSet;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryCodecs;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.TagEntry;
import net.minecraft.tags.TagFile;
import net.minecraft.tags.TagKey;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionUtils;
import net.minecraft.world.item.alchemy.Potions;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity;
import net.minecraft.world.level.block.entity.BrewingStandBlockEntity;
import net.minecraft.world.level.block.entity.FurnaceBlockEntity;
import net.minecraft.world.level.block.entity.HopperBlockEntity;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.LootPool;
import net.minecraft.world.level.storage.loot.LootTable;
import net.minecraft.world.level.storage.loot.entries.LootItem;
import net.minecraft.world.level.storage.loot.functions.SetItemCountFunction;
import net.minecraft.world.level.storage.loot.parameters.LootContextParamSets;
import net.minecraft.world.level.storage.loot.providers.number.ConstantValue;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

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

    @Override
    public void onInitialize() {
        registerGroup1Listeners();
        registerGroup3Content();

        ServerLifecycleEvents.SERVER_STARTED.register(this::onServerStarted);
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
        BlockPos furnacePos = new BlockPos(1150, 100, 1150);
        BlockPos remFurnacePos = new BlockPos(1152, 100, 1150);
        BlockPos brewPos = new BlockPos(1154, 100, 1150);
        BlockPos hopperPos = new BlockPos(1156, 100, 1150);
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
