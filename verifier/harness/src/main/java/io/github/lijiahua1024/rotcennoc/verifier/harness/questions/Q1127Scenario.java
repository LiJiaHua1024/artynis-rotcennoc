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
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

/**
 * Q1127: {@code net/minecraft/world/item/enchantment/Enchantment#m_6081_} (canEnchant).
 *
 * <p>Covers {@code patches/net/minecraft/world/item/enchantment/Enchantment.java.patch#3.1}:
 * delegating {@code canEnchant(stack)} to {@code canApplyAtEnchantingTable(stack)}.
 */
public final class Q1127Scenario implements QuestionScenario {
    private static final ResourceLocation CUSTOM_ITEM_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1127_enchantable_item");

    @Override
    public String questionId() {
        return "Q1127";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Item custom = getOrRegisterCustomItem();
        record(ctx, "custom_sharpness", Enchantments.SHARPNESS.canEnchant(new ItemStack(custom)));
        record(ctx, "custom_efficiency", Enchantments.BLOCK_EFFICIENCY.canEnchant(new ItemStack(custom)));
        record(ctx, "sword_sharpness", Enchantments.SHARPNESS.canEnchant(new ItemStack(Items.IRON_SWORD)));
        record(ctx, "stick_sharpness", Enchantments.SHARPNESS.canEnchant(new ItemStack(Items.STICK)));
    }

    private static void record(ScenarioContext ctx, String caseName, boolean allowed) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("allowed", allowed);
        ctx.recordReturn("Enchantment.canEnchant", out);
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
}
