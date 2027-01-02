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
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

/**
 * Q1062: {@code net/minecraft/world/item/ItemStack#m_41721_} (setDamageValue).
 *
 * <p>Covers {@code patches/net/minecraft/world/item/ItemStack.java.patch#9.3}:
 * delegating {@code setDamageValue(int)} to {@code this.getItem().setDamage(this, damage)}.
 */
public final class Q1062Scenario implements QuestionScenario {
    private static final ResourceLocation CUSTOM_ITEM_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1062_custom_damage_item");

    @Override
    public String questionId() {
        return "Q1062";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Item customItem = getOrRegisterCustomDamageItem();

        ItemStack customPos = new ItemStack(customItem);
        customPos.setDamageValue(10);
        recordStack(ctx, "custom_positive", customPos);

        ItemStack customNeg = new ItemStack(customItem);
        customNeg.setDamageValue(-5);
        recordStack(ctx, "custom_negative", customNeg);

        ItemStack vanillaPos = new ItemStack(Items.IRON_PICKAXE);
        vanillaPos.setDamageValue(12);
        recordStack(ctx, "vanilla_positive", vanillaPos);

        ItemStack vanillaNeg = new ItemStack(Items.IRON_PICKAXE);
        vanillaNeg.setDamageValue(-4);
        recordStack(ctx, "vanilla_negative", vanillaNeg);
    }

    private static void recordStack(ScenarioContext ctx, String caseName, ItemStack stack) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("damageValue", stack.getDamageValue());
        out.add("stack", NbtJson.itemStack(stack));
        ctx.recordReturn("ItemStack.setDamageValue", out);
    }

    @SuppressWarnings("unchecked")
    private static Item getOrRegisterCustomDamageItem() {
        Item existing = ForgeRegistries.ITEMS.getValue(CUSTOM_ITEM_ID);
        if (ForgeRegistries.ITEMS.containsKey(CUSTOM_ITEM_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Item> itemReg = (ForgeRegistry<Item>) ForgeRegistries.ITEMS;
        MappedRegistry<?> builtinItems = (MappedRegistry<?>) (Object) BuiltInRegistries.ITEM;
        builtinItems.unfreeze();
        itemReg.unfreeze();
        try {
            Item custom = new Item(new Item.Properties().durability(100)) {
                @Override
                public void setDamage(ItemStack stack, int damage) {
                    stack.getOrCreateTag().putInt("CustomDamage", damage * 2 + 7);
                    stack.getOrCreateTag().putInt("Damage", Math.max(0, damage + 1));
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
