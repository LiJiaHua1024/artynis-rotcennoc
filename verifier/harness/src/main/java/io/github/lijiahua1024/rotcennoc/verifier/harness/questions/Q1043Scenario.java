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
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

/**
 * Q1043: {@code net/minecraft/world/item/Item#m_142159_} (getBarColor).
 *
 * <p>Covers {@code patches/net/minecraft/world/item/Item.java.patch#6.2}:
 * computes bar color using stack-aware {@code this.getMaxDamage(stack)} instead of {@code this.maxDamage}.
 */
public final class Q1043Scenario implements QuestionScenario {
    private static final ResourceLocation DYNAMIC_DURABILITY_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1043_dynamic_durability_item");

    @Override
    public String questionId() {
        return "Q1043";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Item customItem = getOrRegisterCustomItem();
        ItemStack customStack = new ItemStack(customItem);
        customStack.setDamageValue(5);
        record(ctx, "custom_stack_max_damage", customItem.getBarColor(customStack));

        ItemStack vanillaStack = new ItemStack(Items.IRON_PICKAXE);
        vanillaStack.setDamageValue(50);
        record(ctx, "vanilla_pickaxe", Items.IRON_PICKAXE.getBarColor(vanillaStack));
    }

    private static void record(ScenarioContext ctx, String caseName, int color) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("color", color);
        ctx.recordReturn("Item.getBarColor", out);
    }

    @SuppressWarnings("unchecked")
    private static Item getOrRegisterCustomItem() {
        Item existing = ForgeRegistries.ITEMS.getValue(DYNAMIC_DURABILITY_ID);
        if (ForgeRegistries.ITEMS.containsKey(DYNAMIC_DURABILITY_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Item> itemReg = (ForgeRegistry<Item>) ForgeRegistries.ITEMS;
        MappedRegistry<?> builtinItems = (MappedRegistry<?>) (Object) BuiltInRegistries.ITEM;
        builtinItems.unfreeze();
        itemReg.unfreeze();
        try {
            Item item = new Item(new Item.Properties().durability(10)) {
                @Override
                public int getMaxDamage(ItemStack stack) {
                    return 100;
                }
            };
            itemReg.register(DYNAMIC_DURABILITY_ID, item);
            return item;
        } finally {
            itemReg.freeze();
            builtinItems.freeze();
        }
    }
}
