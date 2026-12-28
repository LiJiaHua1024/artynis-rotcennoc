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
import net.fabricmc.fabric.api.tag.v1.FabricTagFile;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderSet;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryCodecs;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.tags.TagEntry;
import net.minecraft.tags.TagFile;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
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

    @Override
    public void onInitialize() {
        registerGroup1Listeners();

        ServerLifecycleEvents.SERVER_STARTED.register(this::onServerStarted);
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
