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
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

/**
 * Q1131: {@code net/minecraft/world/item/enchantment/EnchantmentHelper#m_220287_} (getEnchantmentCost).
 *
 * <p>Covers {@code patches/net/minecraft/world/item/enchantment/EnchantmentHelper.java.patch#6.1}:
 * uses stack-aware {@code stack.getEnchantmentValue()} instead of {@code item.getEnchantmentValue()}.
 */
public final class Q1131Scenario implements QuestionScenario {
    private static final ResourceLocation CUSTOM_ENCHANT_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1131_enchant_item");

    @Override
    public String questionId() {
        return "Q1131";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Item customItem = getOrRegisterCustomItem();
        record(ctx, "custom_stack_enchant_value",
                EnchantmentHelper.getEnchantmentCost(RandomSource.create(42L), 0, 15, new ItemStack(customItem)));
        record(ctx, "stone_zero",
                EnchantmentHelper.getEnchantmentCost(RandomSource.create(42L), 0, 15, new ItemStack(Items.STONE)));
        record(ctx, "iron_sword",
                EnchantmentHelper.getEnchantmentCost(RandomSource.create(42L), 1, 15, new ItemStack(Items.IRON_SWORD)));
    }

    private static void record(ScenarioContext ctx, String caseName, int cost) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("cost", cost);
        ctx.recordReturn("EnchantmentHelper.getEnchantmentCost", out);
    }

    @SuppressWarnings("unchecked")
    private static Item getOrRegisterCustomItem() {
        Item existing = ForgeRegistries.ITEMS.getValue(CUSTOM_ENCHANT_ID);
        if (ForgeRegistries.ITEMS.containsKey(CUSTOM_ENCHANT_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Item> itemReg = (ForgeRegistry<Item>) ForgeRegistries.ITEMS;
        MappedRegistry<?> builtinItems = (MappedRegistry<?>) (Object) BuiltInRegistries.ITEM;
        builtinItems.unfreeze();
        itemReg.unfreeze();
        try {
            Item item = new Item(new Item.Properties()) {
                @Override
                public int getEnchantmentValue(ItemStack stack) {
                    return 20;
                }
            };
            itemReg.register(CUSTOM_ENCHANT_ID, item);
            return item;
        } finally {
            itemReg.freeze();
            builtinItems.freeze();
        }
    }
}
