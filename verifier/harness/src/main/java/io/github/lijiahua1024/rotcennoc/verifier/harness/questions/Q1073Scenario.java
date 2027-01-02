package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.MapItem;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.saveddata.maps.MapItemSavedData;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

/**
 * Q1073: {@code net/minecraft/world/item/MapItem#m_42853_} (getSavedData(ItemStack, Level)).
 *
 * <p>Covers {@code patches/net/minecraft/world/item/MapItem.java.patch#1.1}:
 * {@code if (map instanceof MapItem) return ((MapItem) map).getCustomMapData(stack, level); return null;}
 * and the default {@code MapItem#getCustomMapData(ItemStack, Level)} helper.
 */
public final class Q1073Scenario implements QuestionScenario {
    private static final ResourceLocation CUSTOM_MAP_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1073_custom_map_item");
    private static final int TEST_MAP_ID = 9001;

    @Override
    public String questionId() {
        return "Q1073";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        MapItem customMapItem = getOrRegisterCustomMapItem();

        MapItemSavedData levelData = MapItemSavedData.createFresh(
                2000.0, 2000.0, (byte) 1, true, false, level.dimension());
        level.setMapData(MapItem.makeKey(TEST_MAP_ID), levelData);

        // Case 1: Vanilla filled map with valid map ID -> hits instanceof MapItem == true and default getCustomMapData.
        ItemStack vanillaMap = new ItemStack(Items.FILLED_MAP);
        vanillaMap.getOrCreateTag().putInt("map", TEST_MAP_ID);
        recordLookup(ctx, "vanilla_filled_map", MapItem.getSavedData(vanillaMap, level));

        // Case 2: Vanilla filled map without map ID -> hits getCustomMapData and returns null.
        ItemStack vanillaNoId = new ItemStack(Items.FILLED_MAP);
        recordLookup(ctx, "vanilla_map_no_id", MapItem.getSavedData(vanillaNoId, level));

        // Case 3: Non-MapItem carrying a "map" NBT tag -> hits instanceof MapItem == false (Forge returns null, vanilla returns data).
        ItemStack nonMapWithTag = new ItemStack(Items.PAPER);
        nonMapWithTag.getOrCreateTag().putInt("map", TEST_MAP_ID);
        recordLookup(ctx, "non_map_item_with_map_tag", MapItem.getSavedData(nonMapWithTag, level));

        // Case 4: Empty stack -> instanceof MapItem == false -> null.
        recordLookup(ctx, "empty_stack", MapItem.getSavedData(ItemStack.EMPTY, level));

        // Case 5: Custom MapItem overriding getCustomMapData -> Forge returns custom data, vanilla returns levelData.
        ItemStack customStack = new ItemStack(customMapItem);
        customStack.getOrCreateTag().putInt("map", TEST_MAP_ID);
        recordLookup(ctx, "custom_map_item_override", MapItem.getSavedData(customStack, level));
    }

    private static void recordLookup(ScenarioContext ctx, String caseName, MapItemSavedData data) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("found", data != null);
        if (data != null) {
            CompoundTag saved = new CompoundTag();
            data.save(saved);
            out.addProperty("xCenter", saved.getInt("xCenter"));
            out.addProperty("zCenter", saved.getInt("zCenter"));
            out.addProperty("scale", saved.getByte("scale"));
            out.addProperty("trackingPosition", saved.getBoolean("trackingPosition"));
        }
        ctx.recordReturn("MapItem.getSavedData", out);
    }

    @SuppressWarnings("unchecked")
    private static MapItem getOrRegisterCustomMapItem() {
        Item existing = ForgeRegistries.ITEMS.getValue(CUSTOM_MAP_ID);
        if (ForgeRegistries.ITEMS.containsKey(CUSTOM_MAP_ID) && existing instanceof MapItem mapItem) {
            return mapItem;
        }
        ForgeRegistry<Item> itemReg = (ForgeRegistry<Item>) ForgeRegistries.ITEMS;
        MappedRegistry<?> builtinItems = (MappedRegistry<?>) (Object) BuiltInRegistries.ITEM;
        builtinItems.unfreeze();
        itemReg.unfreeze();
        try {
            MapItem custom = new MapItem(new Item.Properties()) {
                @Override
                protected MapItemSavedData getCustomMapData(ItemStack stack, Level lvl) {
                    return MapItemSavedData.createFresh(1234.0, 5678.0, (byte) 2, false, false, lvl.dimension());
                }
            };
            itemReg.register(CUSTOM_MAP_ID, custom);
            return custom;
        } finally {
            itemReg.freeze();
            builtinItems.freeze();
        }
    }
}
