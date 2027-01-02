package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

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
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.EnchantmentCategory;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

import java.util.Collection;
import java.util.Set;

/**
 * Q1031: {@code net/minecraft/world/item/CreativeModeTabs#m_269182_} (generateEnchantmentBookTypesOnlyMaxLevel).
 *
 * <p>Covers {@code patches/net/minecraft/world/item/CreativeModeTabs.java.patch#1.1}:
 * {@code enchantment.allowedInCreativeTab(Items.ENCHANTED_BOOK, categories)} instead of
 * {@code categories.contains(enchantment.category)}.
 */
public final class Q1031Scenario implements QuestionScenario {
    private static final ResourceLocation CUSTOM_ENCH_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1031_tab_override_ench");

    @Override
    public String questionId() {
        return "Q1031";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Enchantment customEnch = getOrRegisterCustomEnchantment();

        CreativeModeTab.ItemDisplayParameters params =
                new CreativeModeTab.ItemDisplayParameters(FeatureFlags.VANILLA_SET, false, server.registryAccess());
        CreativeModeTabs.tryRebuildTabContents(FeatureFlags.VANILLA_SET, false, server.registryAccess());
        CreativeModeTab toolsTab = BuiltInRegistries.CREATIVE_MODE_TAB.get(CreativeModeTabs.TOOLS_AND_UTILITIES);
        CreativeModeTab combatTab = BuiltInRegistries.CREATIVE_MODE_TAB.get(CreativeModeTabs.COMBAT);
        CreativeModeTab ingredientsTab = BuiltInRegistries.CREATIVE_MODE_TAB.get(CreativeModeTabs.INGREDIENTS);

        if (toolsTab != null) {
            toolsTab.buildContents(params);
        }
        if (combatTab != null) {
            combatTab.buildContents(params);
        }
        if (ingredientsTab != null) {
            ingredientsTab.buildContents(params);
        }

        int totalTabsWithEnch = 0;
        for (CreativeModeTab tab : CreativeModeTabs.allTabs()) {
            tab.buildContents(params);
            if (hasEnchantment(tab.getDisplayItems(), customEnch)) {
                totalTabsWithEnch++;
            }
        }

        JsonObject out = new JsonObject();
        out.addProperty("toolsDisplayCount", toolsTab == null ? -1 : toolsTab.getDisplayItems().size());
        out.addProperty("combatDisplayCount", combatTab == null ? -1 : combatTab.getDisplayItems().size());
        out.addProperty("ingredientsDisplayCount", ingredientsTab == null ? -1 : ingredientsTab.getDisplayItems().size());
        out.addProperty("totalTabsWithEnch", totalTabsWithEnch);
        out.addProperty("inToolsDisplay", toolsTab != null && hasEnchantment(toolsTab.getDisplayItems(), customEnch));
        out.addProperty("inToolsSearch", toolsTab != null && hasEnchantment(toolsTab.getSearchTabDisplayItems(), customEnch));
        out.addProperty("inCombatDisplay", combatTab != null && hasEnchantment(combatTab.getDisplayItems(), customEnch));
        out.addProperty("inCombatSearch", combatTab != null && hasEnchantment(combatTab.getSearchTabDisplayItems(), customEnch));
        out.addProperty("inIngredientsDisplay", ingredientsTab != null && hasEnchantment(ingredientsTab.getDisplayItems(), customEnch));
        out.addProperty("inIngredientsSearch", ingredientsTab != null && hasEnchantment(ingredientsTab.getSearchTabDisplayItems(), customEnch));
        ctx.recordReturn("CreativeModeTabs.generateEnchantmentBookTypesOnlyMaxLevel", out);
    }

    private static boolean hasEnchantment(Collection<ItemStack> items, Enchantment target) {
        for (ItemStack stack : items) {
            if (EnchantmentHelper.getEnchantments(stack).containsKey(target)) {
                return true;
            }
        }
        return false;
    }

    @SuppressWarnings("unchecked")
    private static Enchantment getOrRegisterCustomEnchantment() {
        Enchantment existing = ForgeRegistries.ENCHANTMENTS.getValue(CUSTOM_ENCH_ID);
        if (ForgeRegistries.ENCHANTMENTS.containsKey(CUSTOM_ENCH_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Enchantment> enchReg = (ForgeRegistry<Enchantment>) ForgeRegistries.ENCHANTMENTS;
        MappedRegistry<?> builtinEnch = (MappedRegistry<?>) (Object) BuiltInRegistries.ENCHANTMENT;
        builtinEnch.unfreeze();
        enchReg.unfreeze();
        try {
            // Category is ARMOR, yet allowedInCreativeTab returns true for every category set.
            Enchantment ench = new Enchantment(
                    Enchantment.Rarity.COMMON,
                    EnchantmentCategory.ARMOR,
                    new EquipmentSlot[]{EquipmentSlot.HEAD}) {
                @Override
                public boolean allowedInCreativeTab(Item book, Set<EnchantmentCategory> allowedCategories) {
                    return true;
                }
            };
            enchReg.register(CUSTOM_ENCH_ID, ench);
            return ench;
        } finally {
            enchReg.freeze();
            builtinEnch.freeze();
        }
    }
}
