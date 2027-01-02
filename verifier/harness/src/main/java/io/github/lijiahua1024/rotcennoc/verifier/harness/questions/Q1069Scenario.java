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
 * Q1069: {@code net/minecraft/world/item/ItemStack#m_41773_} (getDamageValue).
 *
 * <p>Covers {@code ItemStack.java.patch#9.2}: delegating to {@code this.getItem().getDamage(this)}
 * instead of reading {@code this.tag.getInt("Damage")}.
 */
public final class Q1069Scenario implements QuestionScenario {
    private static final ResourceLocation CUSTOM_ITEM_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1069_custom_damage_value");

    @Override
    public String questionId() {
        return "Q1069";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Item custom = getOrRegisterCustomItem();

        ItemStack customStack = new ItemStack(custom);
        customStack.getOrCreateTag().putInt("Damage", 5);
        customStack.getOrCreateTag().putInt("CustomDmg", 37);

        ItemStack vanillaTagged = new ItemStack(Items.IRON_PICKAXE);
        vanillaTagged.getOrCreateTag().putInt("Damage", 12);

        ItemStack vanillaUntagged = new ItemStack(Items.IRON_PICKAXE);

        JsonObject out = new JsonObject();
        out.addProperty("customDamageValue", customStack.getDamageValue());
        out.addProperty("vanillaTagged", vanillaTagged.getDamageValue());
        out.addProperty("vanillaUntagged", vanillaUntagged.getDamageValue());
        ctx.recordReturn("ItemStack.getDamageValue", out);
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
            Item item = new Item(new Item.Properties().durability(100)) {
                @Override
                public int getDamage(ItemStack stack) {
                    return stack.hasTag() ? stack.getTag().getInt("CustomDmg") : 0;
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
