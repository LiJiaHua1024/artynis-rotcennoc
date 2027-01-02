package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

/**
 * Q1136: {@code net/minecraft/world/item/enchantment/EnchantmentHelper#m_44843_} (getItemEnchantmentLevel).
 *
 * <p>Covers {@code patches/net/minecraft/world/item/enchantment/EnchantmentHelper.java.patch#1.2}:
 * delegating to {@code stack.getEnchantmentLevel(enchantment)}.
 */
public final class Q1136Scenario implements QuestionScenario {
    private static final ResourceLocation VIRTUAL_ENCH_ITEM_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1136_virtual_ench_item");

    @Override
    public String questionId() {
        return "Q1136";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Item custom = getOrRegisterItem();
        ItemStack stack = new ItemStack(custom);
        JsonObject out = new JsonObject();
        out.addProperty("sharpnessLevel", EnchantmentHelper.getItemEnchantmentLevel(Enchantments.SHARPNESS, stack));
        out.addProperty("unbreakingLevel", EnchantmentHelper.getItemEnchantmentLevel(Enchantments.UNBREAKING, stack));
        ctx.recordReturn("EnchantmentHelper.getItemEnchantmentLevel", out);
    }

    @SuppressWarnings("unchecked")
    private static Item getOrRegisterItem() {
        Item existing = ForgeRegistries.ITEMS.getValue(VIRTUAL_ENCH_ITEM_ID);
        if (ForgeRegistries.ITEMS.containsKey(VIRTUAL_ENCH_ITEM_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Item> itemReg = (ForgeRegistry<Item>) ForgeRegistries.ITEMS;
        MappedRegistry<Item> builtinItems = (MappedRegistry<Item>) (Object) BuiltInRegistries.ITEM;
        builtinItems.unfreeze();
        itemReg.unfreeze();
        try {
            Item item = new Item(new Item.Properties()) {
                @Override
                public int getEnchantmentLevel(ItemStack stack, Enchantment enchantment) {
                    return enchantment == Enchantments.SHARPNESS ? 5 : 0;
                }
            };
            Registry.register(builtinItems, VIRTUAL_ENCH_ITEM_ID, item);
            return item;
        } finally {
            itemReg.freeze();
            builtinItems.freeze();
        }
    }
}
