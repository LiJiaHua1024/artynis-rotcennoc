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
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

/**
 * Q1070: {@code net/minecraft/world/item/ItemStack#getMaxDamage}.
 *
 * <p>Covers {@code ItemStack.java.patch#9.4}: calling {@code this.getItem().getMaxDamage(this)}
 * instead of stack-insensitive {@code this.getItem().getMaxDamage()}.
 */
public final class Q1070Scenario implements QuestionScenario {
    private static final ResourceLocation CUSTOM_DMG_ITEM_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1070_stack_max_damage_item");

    @Override
    public String questionId() {
        return "Q1070";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Item custom = getOrRegisterCustomItem();

        ItemStack high = new ItemStack(custom);
        high.getOrCreateTag().putInt("cap", 250);
        recordMaxDamage(ctx, "custom_nbt_250", high);

        ItemStack low = new ItemStack(custom);
        low.getOrCreateTag().putInt("cap", 12);
        recordMaxDamage(ctx, "custom_nbt_12", low);

        recordMaxDamage(ctx, "custom_default", new ItemStack(custom));
    }

    private static void recordMaxDamage(ScenarioContext ctx, String caseName, ItemStack stack) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("maxDamage", stack.getMaxDamage());
        ctx.recordReturn("ItemStack.getMaxDamage", out);
    }

    @SuppressWarnings("unchecked")
    private static Item getOrRegisterCustomItem() {
        Item existing = ForgeRegistries.ITEMS.getValue(CUSTOM_DMG_ITEM_ID);
        if (ForgeRegistries.ITEMS.containsKey(CUSTOM_DMG_ITEM_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Item> itemReg = (ForgeRegistry<Item>) ForgeRegistries.ITEMS;
        MappedRegistry<?> builtinItems = (MappedRegistry<?>) (Object) BuiltInRegistries.ITEM;
        builtinItems.unfreeze();
        itemReg.unfreeze();
        try {
            Item custom = new Item(new Item.Properties().durability(50)) {
                @Override
                public int getMaxDamage(ItemStack stack) {
                    return stack.hasTag() && stack.getTag().contains("cap") ? stack.getTag().getInt("cap") : 50;
                }
            };
            itemReg.register(CUSTOM_DMG_ITEM_ID, custom);
            return custom;
        } finally {
            itemReg.freeze();
            builtinItems.freeze();
        }
    }
}
