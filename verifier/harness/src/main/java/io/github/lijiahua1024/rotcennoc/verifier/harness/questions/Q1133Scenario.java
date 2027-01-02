package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.EnchantmentCategory;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.EnchantmentInstance;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Q1133: {@code net/minecraft/world/item/enchantment/EnchantmentHelper#m_44817_} (getAvailableEnchantmentResults).
 *
 * <p>Covers {@code patches/net/minecraft/world/item/enchantment/EnchantmentHelper.java.patch#8.1}:
 * checking {@code enchantment.canApplyAtEnchantingTable(stack)} and {@code enchantment.isAllowedOnBooks()}.
 */
public final class Q1133Scenario implements QuestionScenario {
    private static final ResourceLocation CUSTOM_ITEM_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1133_sharpness_only_item");
    private static final ResourceLocation NO_BOOK_ENCH_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1133_no_book_ench");

    @Override
    public String questionId() {
        return "Q1133";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Item customItem = getOrRegisterCustomItem();
        Enchantment noBookEnch = getOrRegisterNoBookEnchantment();

        recordResults(ctx, "custom_item_table", 15, new ItemStack(customItem), false, noBookEnch);
        recordResults(ctx, "book_no_treasure", 15, new ItemStack(Items.BOOK), false, noBookEnch);
        recordResults(ctx, "book_with_treasure", 30, new ItemStack(Items.BOOK), true, noBookEnch);
        recordResults(ctx, "iron_sword_table", 15, new ItemStack(Items.IRON_SWORD), false, noBookEnch);
    }

    private static void recordResults(ScenarioContext ctx, String caseName, int enchLevel,
                                      ItemStack stack, boolean allowTreasure, Enchantment noBookEnch) {
        List<EnchantmentInstance> results =
                EnchantmentHelper.getAvailableEnchantmentResults(enchLevel, stack, allowTreasure);
        List<String> keys = new ArrayList<>(results.size());
        boolean containsSharpness = false;
        boolean containsNoBookEnch = false;
        for (EnchantmentInstance inst : results) {
            ResourceLocation id = BuiltInRegistries.ENCHANTMENT.getKey(inst.enchantment);
            keys.add((id == null ? "null" : id.toString()) + ":" + inst.level);
            if (inst.enchantment == Enchantments.SHARPNESS) {
                containsSharpness = true;
            }
            if (inst.enchantment == noBookEnch) {
                containsNoBookEnch = true;
            }
        }
        Collections.sort(keys);
        JsonArray arr = new JsonArray();
        for (String k : keys) {
            arr.add(k);
        }
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("containsSharpness", containsSharpness);
        out.addProperty("containsNoBookEnch", containsNoBookEnch);
        out.add("results", arr);
        ctx.recordReturn("EnchantmentHelper.getAvailableEnchantmentResults", out);
    }

    @SuppressWarnings("unchecked")
    private static Item getOrRegisterCustomItem() {
        Item existing = ForgeRegistries.ITEMS.getValue(CUSTOM_ITEM_ID);
        if (ForgeRegistries.ITEMS.containsKey(CUSTOM_ITEM_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Item> itemReg = (ForgeRegistry<Item>) ForgeRegistries.ITEMS;
        MappedRegistry<?> builtinItems = (MappedRegistry<?>) (Object) BuiltInRegistries.ITEM;
        builtinItems.unfreeze();
        itemReg.unfreeze();
        try {
            Item item = new Item(new Item.Properties()) {
                @Override
                public boolean canApplyAtEnchantingTable(ItemStack stack, Enchantment enchantment) {
                    return enchantment == Enchantments.SHARPNESS;
                }
            };
            itemReg.register(CUSTOM_ITEM_ID, item);
            return item;
        } finally {
            itemReg.freeze();
            builtinItems.freeze();
        }
    }

    @SuppressWarnings("unchecked")
    private static Enchantment getOrRegisterNoBookEnchantment() {
        Enchantment existing = ForgeRegistries.ENCHANTMENTS.getValue(NO_BOOK_ENCH_ID);
        if (ForgeRegistries.ENCHANTMENTS.containsKey(NO_BOOK_ENCH_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Enchantment> enchReg = (ForgeRegistry<Enchantment>) ForgeRegistries.ENCHANTMENTS;
        MappedRegistry<?> builtinEnch = (MappedRegistry<?>) (Object) BuiltInRegistries.ENCHANTMENT;
        builtinEnch.unfreeze();
        enchReg.unfreeze();
        try {
            Enchantment ench = new Enchantment(
                    Enchantment.Rarity.COMMON,
                    EnchantmentCategory.WEAPON,
                    new EquipmentSlot[]{EquipmentSlot.MAINHAND}) {
                @Override
                public int getMinCost(int enchantmentLevel) {
                    return 1;
                }

                @Override
                public int getMaxCost(int enchantmentLevel) {
                    return 40;
                }

                @Override
                public boolean isAllowedOnBooks() {
                    return false;
                }
            };
            enchReg.register(NO_BOOK_ENCH_ID, ench);
            return ench;
        } finally {
            enchReg.freeze();
            builtinEnch.freeze();
        }
    }
}
