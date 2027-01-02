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
 * Q1068: {@code net/minecraft/world/item/ItemStack#m_41768_} (isDamaged).
 *
 * <p>Covers {@code patches/net/minecraft/world/item/ItemStack.java.patch#9.1}:
 * delegates to {@code Item#isDamaged(ItemStack)} instead of {@code getDamageValue() > 0}.
 */
public final class Q1068Scenario implements QuestionScenario {
    private static final ResourceLocation DAMAGED_ITEM_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1068_always_damaged");

    @Override
    public String questionId() {
        return "Q1068";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Item custom = getOrRegisterDamagedItem();
        record(ctx, "custom_zero_damage_value", new ItemStack(custom));
        record(ctx, "vanilla_undamaged_pickaxe", new ItemStack(Items.IRON_PICKAXE));
        record(ctx, "non_damageable_stick", new ItemStack(Items.STICK));
    }

    private static void record(ScenarioContext ctx, String caseName, ItemStack stack) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("isDamaged", stack.isDamaged());
        ctx.recordReturn("ItemStack.isDamaged", out);
    }

    @SuppressWarnings("unchecked")
    private static Item getOrRegisterDamagedItem() {
        Item existing = ForgeRegistries.ITEMS.getValue(DAMAGED_ITEM_ID);
        if (ForgeRegistries.ITEMS.containsKey(DAMAGED_ITEM_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Item> itemReg = (ForgeRegistry<Item>) ForgeRegistries.ITEMS;
        MappedRegistry<?> builtinItems = (MappedRegistry<?>) (Object) BuiltInRegistries.ITEM;
        builtinItems.unfreeze();
        itemReg.unfreeze();
        try {
            Item item = new Item(new Item.Properties().durability(100)) {
                @Override
                public boolean isDamaged(ItemStack stack) {
                    return true;
                }
            };
            itemReg.register(DAMAGED_ITEM_ID, item);
            return item;
        } finally {
            itemReg.freeze();
            builtinItems.freeze();
        }
    }
}
