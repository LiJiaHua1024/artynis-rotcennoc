package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.NbtJson;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.MobType;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

import java.util.Map;

/**
 * Q1137: {@code net/minecraft/world/item/enchantment/EnchantmentHelper#m_44850_} (runIterationOnItem).
 *
 * <p>Covers {@code patches/net/minecraft/world/item/enchantment/EnchantmentHelper.java.patch#2.1}:
 * delegating iteration to {@code stack.getAllEnchantments()} to include non-NBT enchantments.
 */
public final class Q1137Scenario implements QuestionScenario {
    private static final ResourceLocation CUSTOM_ITEM_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1137_virtual_enchant_item");

    @Override
    public String questionId() {
        return "Q1137";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Item customItem = getOrRegisterCustomItem();
        ItemStack customStack = new ItemStack(customItem);
        ItemStack vanillaStack = new ItemStack(Items.IRON_SWORD);

        JsonObject out = new JsonObject();
        out.addProperty("customBonus", NbtJson.f(EnchantmentHelper.getDamageBonus(customStack, MobType.UNDEFINED)));
        out.addProperty("vanillaBonus", NbtJson.f(EnchantmentHelper.getDamageBonus(vanillaStack, MobType.UNDEFINED)));
        out.addProperty("emptyBonus", NbtJson.f(EnchantmentHelper.getDamageBonus(ItemStack.EMPTY, MobType.UNDEFINED)));
        ctx.recordReturn("EnchantmentHelper.runIterationOnItem", out);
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
            Item custom = new Item(new Item.Properties()) {
                @Override
                public Map<Enchantment, Integer> getAllEnchantments(ItemStack stack) {
                    return Map.of(Enchantments.SHARPNESS, 3);
                }
            };
            itemReg.register(CUSTOM_ITEM_ID, custom);
            return custom;
        } finally {
            itemReg.freeze();
            builtinItems.freeze();
        }
    }
}
