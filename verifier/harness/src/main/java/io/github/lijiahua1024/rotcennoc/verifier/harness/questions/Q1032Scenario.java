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
import net.minecraft.world.flag.FeatureFlags;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.EnchantmentCategory;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;

/**
 * Q1032: {@code net/minecraft/world/item/CreativeModeTabs#m_269335_}
 * (generateEnchantmentBookTypesAllLevels).
 *
 * <p>Covers {@code CreativeModeTabs.java.patch#2.1}: filtering enchanted books with
 * {@code enchantment.allowedInCreativeTab(Items.ENCHANTED_BOOK, categories)} instead of
 * {@code categories.contains(enchantment.category)}.
 */
public final class Q1032Scenario implements QuestionScenario {
    private static final ResourceLocation HIDDEN_ENCH_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1032_hidden_weapon_ench");
    private static final ResourceLocation SHOWN_ENCH_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1032_shown_armor_ench");

    @Override
    public String questionId() {
        return "Q1032";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Enchantment hidden = getOrRegisterHidden();
        Enchantment shown = getOrRegisterShown();

        CreativeModeTabs.tryRebuildTabContents(FeatureFlags.VANILLA_SET, false, server.registryAccess());

        List<String> hiddenTabs = findTabsContaining(hidden);
        List<String> shownTabs = findTabsContaining(shown);

        JsonObject out = new JsonObject();
        out.add("hiddenInTabs", toJsonArray(hiddenTabs));
        out.add("shownInTabs", toJsonArray(shownTabs));
        ctx.recordReturn("CreativeModeTabs.generateEnchantmentBookTypesAllLevels", out);
    }

    private static List<String> findTabsContaining(Enchantment target) {
        List<String> hits = new ArrayList<>();
        for (CreativeModeTab tab : CreativeModeTabs.allTabs()) {
            ResourceLocation tabId = BuiltInRegistries.CREATIVE_MODE_TAB.getKey(tab);
            if (tabId == null) {
                continue;
            }
            int levels = 0;
            for (ItemStack stack : tab.getDisplayItems()) {
                if (stack.is(Items.ENCHANTED_BOOK) && EnchantmentHelper.getEnchantments(stack).containsKey(target)) {
                    levels++;
                }
            }
            if (levels > 0) {
                hits.add(tabId + ":" + levels);
            }
        }
        Collections.sort(hits);
        return hits;
    }

    private static JsonArray toJsonArray(List<String> list) {
        JsonArray arr = new JsonArray();
        for (String s : list) {
            arr.add(s);
        }
        return arr;
    }

    @SuppressWarnings("unchecked")
    private static Enchantment getOrRegisterHidden() {
        Enchantment existing = ForgeRegistries.ENCHANTMENTS.getValue(HIDDEN_ENCH_ID);
        if (ForgeRegistries.ENCHANTMENTS.containsKey(HIDDEN_ENCH_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Enchantment> reg = (ForgeRegistry<Enchantment>) ForgeRegistries.ENCHANTMENTS;
        MappedRegistry<?> builtin = (MappedRegistry<?>) (Object) BuiltInRegistries.ENCHANTMENT;
        builtin.unfreeze();
        reg.unfreeze();
        try {
            Enchantment e = new Enchantment(Enchantment.Rarity.COMMON, EnchantmentCategory.WEAPON,
                    new EquipmentSlot[]{EquipmentSlot.MAINHAND}) {
                @Override
                public int getMaxLevel() {
                    return 2;
                }

                @Override
                public boolean allowedInCreativeTab(Item book, Set<EnchantmentCategory> allowedCategories) {
                    return false;
                }
            };
            reg.register(HIDDEN_ENCH_ID, e);
            return e;
        } finally {
            reg.freeze();
            builtin.freeze();
        }
    }

    @SuppressWarnings("unchecked")
    private static Enchantment getOrRegisterShown() {
        Enchantment existing = ForgeRegistries.ENCHANTMENTS.getValue(SHOWN_ENCH_ID);
        if (ForgeRegistries.ENCHANTMENTS.containsKey(SHOWN_ENCH_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Enchantment> reg = (ForgeRegistry<Enchantment>) ForgeRegistries.ENCHANTMENTS;
        MappedRegistry<?> builtin = (MappedRegistry<?>) (Object) BuiltInRegistries.ENCHANTMENT;
        builtin.unfreeze();
        reg.unfreeze();
        try {
            Enchantment e = new Enchantment(Enchantment.Rarity.COMMON, EnchantmentCategory.ARMOR,
                    new EquipmentSlot[]{EquipmentSlot.CHEST}) {
                @Override
                public int getMaxLevel() {
                    return 2;
                }

                @Override
                public boolean allowedInCreativeTab(Item book, Set<EnchantmentCategory> allowedCategories) {
                    return allowedCategories.contains(EnchantmentCategory.WEAPON);
                }
            };
            reg.register(SHOWN_ENCH_ID, e);
            return e;
        } finally {
            reg.freeze();
            builtin.freeze();
        }
    }
}
