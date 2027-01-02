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
 * Q1048: {@code net/minecraft/world/item/Item#isEnchantable}.
 *
 * <p>Covers {@code Item.java.patch#9.1}:
 * {@code return this.getMaxStackSize(stack) == 1 && this.isDamageable(stack);} replacing the
 * stack-insensitive {@code getMaxStackSize() == 1 && canBeDepleted()}.
 */
public final class Q1048Scenario implements QuestionScenario {
    private static final ResourceLocation CUSTOM_ITEM_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1048_stack_sensitive_item");

    @Override
    public String questionId() {
        return "Q1048";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Item custom = getOrRegisterCustomItem();

        // All 4 NBT combinations exercise both stack-sensitive Forge hooks and both && edges.
        recordEnchantable(ctx, "custom_one_dmg", makeStack(custom, true, true));
        recordEnchantable(ctx, "custom_one_nodmg", makeStack(custom, true, false));
        recordEnchantable(ctx, "custom_stack_dmg", makeStack(custom, false, true));
        recordEnchantable(ctx, "custom_stack_nodmg", makeStack(custom, false, false));

        // Vanilla controls.
        recordEnchantable(ctx, "vanilla_iron_sword", new ItemStack(Items.IRON_SWORD));
        recordEnchantable(ctx, "vanilla_bucket", new ItemStack(Items.BUCKET));
        recordEnchantable(ctx, "vanilla_stick", new ItemStack(Items.STICK));
    }

    private static ItemStack makeStack(Item item, boolean maxOne, boolean damageable) {
        ItemStack stack = new ItemStack(item);
        stack.getOrCreateTag().putBoolean("one", maxOne);
        stack.getOrCreateTag().putBoolean("dmg", damageable);
        return stack;
    }

    private static void recordEnchantable(ScenarioContext ctx, String caseName, ItemStack stack) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("enchantable", stack.getItem().isEnchantable(stack));
        ctx.recordReturn("Item.isEnchantable", out);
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
            Item custom = new Item(new Item.Properties().stacksTo(16)) {
                @Override
                public int getMaxStackSize(ItemStack stack) {
                    return stack.hasTag() && stack.getTag().getBoolean("one") ? 1 : 16;
                }

                @Override
                public boolean isDamageable(ItemStack stack) {
                    return stack.hasTag() && stack.getTag().getBoolean("dmg");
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
