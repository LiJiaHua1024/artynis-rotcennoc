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
import net.minecraft.world.item.Items;
import net.minecraft.world.item.ShearsItem;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

/**
 * Q1126: {@code net/minecraft/world/item/enchantment/DiggingEnchantment#m_6081_} (canEnchant).
 *
 * <p>Covers {@code patches/net/minecraft/world/item/enchantment/DiggingEnchantment.java.patch#1.1}:
 * checking {@code stack.getItem() instanceof ShearsItem} instead of {@code stack.is(Items.SHEARS)}.
 */
public final class Q1126Scenario implements QuestionScenario {
    private static final ResourceLocation CUSTOM_SHEARS_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1126_custom_shears");

    @Override
    public String questionId() {
        return "Q1126";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Item customShears = getOrRegisterCustomShears();
        record(ctx, "custom_shears", Enchantments.BLOCK_EFFICIENCY.canEnchant(new ItemStack(customShears)));
        record(ctx, "vanilla_shears", Enchantments.BLOCK_EFFICIENCY.canEnchant(new ItemStack(Items.SHEARS)));
        record(ctx, "stick", Enchantments.BLOCK_EFFICIENCY.canEnchant(new ItemStack(Items.STICK)));
    }

    private static void record(ScenarioContext ctx, String caseName, boolean canEnchant) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("canEnchant", canEnchant);
        ctx.recordReturn("DiggingEnchantment.canEnchant", out);
    }

    @SuppressWarnings("unchecked")
    private static Item getOrRegisterCustomShears() {
        Item existing = ForgeRegistries.ITEMS.getValue(CUSTOM_SHEARS_ID);
        if (ForgeRegistries.ITEMS.containsKey(CUSTOM_SHEARS_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Item> itemReg = (ForgeRegistry<Item>) ForgeRegistries.ITEMS;
        MappedRegistry<Item> builtinItems = (MappedRegistry<Item>) (Object) BuiltInRegistries.ITEM;
        builtinItems.unfreeze();
        itemReg.unfreeze();
        try {
            Item item = new ShearsItem(new Item.Properties().durability(50));
            Registry.register(builtinItems, CUSTOM_SHEARS_ID, item);
            return item;
        } finally {
            itemReg.freeze();
            builtinItems.freeze();
        }
    }
}
