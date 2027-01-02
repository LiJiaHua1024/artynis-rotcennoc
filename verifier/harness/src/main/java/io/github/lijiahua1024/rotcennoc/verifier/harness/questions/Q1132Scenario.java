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
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.SwordItem;
import net.minecraft.world.item.Tier;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.EnchantmentInstance;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

import java.util.List;

/**
 * Q1132: {@code net/minecraft/world/item/enchantment/EnchantmentHelper#m_220297_}
 * (selectEnchantment).
 *
 * <p>Covers {@code EnchantmentHelper.java.patch#7.1}: using stack-sensitive
 * {@code stack.getEnchantmentValue()} instead of {@code item.getEnchantmentValue()}.
 */
public final class Q1132Scenario implements QuestionScenario {
    private static final ResourceLocation CUSTOM_SWORD_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1132_dynamic_ench_sword");

    @Override
    public String questionId() {
        return "Q1132";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Item customSword = getOrRegisterCustomSword();

        // Key discriminator: base Tier enchantability is 0, stack-sensitive override returns 25.
        // Forge returns enchantments; reverted vanilla returns empty list.
        record(ctx, "custom_sword_level30", new ItemStack(customSword), 30, false);
        record(ctx, "vanilla_iron_sword_level30", new ItemStack(Items.IRON_SWORD), 30, false);
        record(ctx, "vanilla_stone_level30", new ItemStack(Items.STONE), 30, false);
    }

    private static void record(ScenarioContext ctx, String caseName, ItemStack stack, int levelVal, boolean treasure) {
        List<EnchantmentInstance> list = EnchantmentHelper.selectEnchantment(
                RandomSource.create(1132L), stack, levelVal, treasure);
        JsonArray arr = new JsonArray();
        for (EnchantmentInstance inst : list) {
            JsonObject row = new JsonObject();
            row.addProperty("id", BuiltInRegistries.ENCHANTMENT.getKey(inst.enchantment).toString());
            row.addProperty("level", inst.level);
            arr.add(row);
        }
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("count", list.size());
        out.add("enchantments", arr);
        ctx.recordReturn("EnchantmentHelper.selectEnchantment", out);
    }

    @SuppressWarnings("unchecked")
    private static Item getOrRegisterCustomSword() {
        Item existing = ForgeRegistries.ITEMS.getValue(CUSTOM_SWORD_ID);
        if (ForgeRegistries.ITEMS.containsKey(CUSTOM_SWORD_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Item> itemReg = (ForgeRegistry<Item>) ForgeRegistries.ITEMS;
        MappedRegistry<?> builtinItems = (MappedRegistry<?>) (Object) BuiltInRegistries.ITEM;
        builtinItems.unfreeze();
        itemReg.unfreeze();
        try {
            Item sword = new SwordItem(new ZeroEnchTier(), 3, -2.4F, new Item.Properties()) {
                @Override
                public int getEnchantmentValue(ItemStack stack) {
                    return 25;
                }
            };
            itemReg.register(CUSTOM_SWORD_ID, sword);
            return sword;
        } finally {
            itemReg.freeze();
            builtinItems.freeze();
        }
    }

    private static final class ZeroEnchTier implements Tier {
        @Override
        public int getUses() {
            return 100;
        }

        @Override
        public float getSpeed() {
            return 4.0F;
        }

        @Override
        public float getAttackDamageBonus() {
            return 1.0F;
        }

        @Override
        public int getLevel() {
            return 1;
        }

        @Override
        public int getEnchantmentValue() {
            return 0;
        }

        @Override
        public Ingredient getRepairIngredient() {
            return Ingredient.EMPTY;
        }
    }
}
