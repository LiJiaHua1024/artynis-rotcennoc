package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.advancements.critereon.EnchantmentPredicate;
import net.minecraft.advancements.critereon.ItemPredicate;
import net.minecraft.advancements.critereon.MinMaxBounds;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

import java.util.Map;

/**
 * Q0022: {@code net/minecraft/advancements/critereon/ItemPredicate#m_45049_} (matches).
 *
 * <p>Covers {@code patches/net/minecraft/advancements/critereon/ItemPredicate.java.patch#2.1}:
 * reading enchantments via {@code stack.getAllEnchantments()} instead of
 * {@code EnchantmentHelper.deserializeEnchantments(stack.getEnchantmentTags())}.
 */
public final class Q0022Scenario implements QuestionScenario {
    private static final ResourceLocation CUSTOM_ITEM_ID =
            new ResourceLocation(TestMod.MOD_ID, "q0022_virtual_enchant_item");

    @Override
    public String questionId() {
        return "Q0022";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Item customItem = getOrRegisterCustomItem();
        ItemStack customStack = new ItemStack(customItem);
        ItemStack plainSword = new ItemStack(Items.IRON_SWORD);
        ItemStack enchantedSword = new ItemStack(Items.IRON_SWORD);
        enchantedSword.enchant(Enchantments.SHARPNESS, 3);

        ItemPredicate sharp3 = ItemPredicate.Builder.item()
                .hasEnchantment(new EnchantmentPredicate(Enchantments.SHARPNESS, MinMaxBounds.Ints.atLeast(3)))
                .build();
        ItemPredicate sharp4 = ItemPredicate.Builder.item()
                .hasEnchantment(new EnchantmentPredicate(Enchantments.SHARPNESS, MinMaxBounds.Ints.atLeast(4)))
                .build();

        recordMatch(ctx, "custom_meets_sharp3", sharp3.matches(customStack));
        recordMatch(ctx, "custom_fails_sharp4", sharp4.matches(customStack));
        recordMatch(ctx, "vanilla_plain_sword_fails_sharp3", sharp3.matches(plainSword));
        recordMatch(ctx, "vanilla_enchanted_sword_meets_sharp3", sharp3.matches(enchantedSword));
    }

    private static void recordMatch(ScenarioContext ctx, String caseName, boolean matched) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("matched", matched);
        ctx.recordReturn("ItemPredicate.matches", out);
    }

    @SuppressWarnings("unchecked")
    private static Item getOrRegisterCustomItem() {
        Item existing = ForgeRegistries.ITEMS.getValue(CUSTOM_ITEM_ID);
        if (ForgeRegistries.ITEMS.containsKey(CUSTOM_ITEM_ID) && existing instanceof VirtualEnchantItem) {
            return existing;
        }
        ForgeRegistry<Item> itemReg = (ForgeRegistry<Item>) ForgeRegistries.ITEMS;
        MappedRegistry<?> builtinItems = (MappedRegistry<?>) (Object) BuiltInRegistries.ITEM;
        builtinItems.unfreeze();
        itemReg.unfreeze();
        try {
            Item custom = new VirtualEnchantItem(new Item.Properties());
            itemReg.register(CUSTOM_ITEM_ID, custom);
            return custom;
        } finally {
            itemReg.freeze();
            builtinItems.freeze();
        }
    }

    private static final class VirtualEnchantItem extends Item {
        private VirtualEnchantItem(Item.Properties properties) {
            super(properties);
        }

        @Override
        public Map<Enchantment, Integer> getAllEnchantments(ItemStack stack) {
            return Map.of(Enchantments.SHARPNESS, 3);
        }

        @Override
        public int getEnchantmentLevel(ItemStack stack, Enchantment enchantment) {
            return enchantment == Enchantments.SHARPNESS ? 3 : 0;
        }
    }
}
