package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

/**
 * Q1066: {@code net/minecraft/world/item/ItemStack#m_41751_} (setTag).
 *
 * <p>Covers {@code patches/net/minecraft/world/item/ItemStack.java.patch#14.1}:
 * checking {@code item.isDamageable(this)} instead of {@code item.canBeDepleted()}.
 */
public final class Q1066Scenario implements QuestionScenario {
    private static final ResourceLocation DAMAGEABLE_ITEM_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1066_damageable_item");

    @Override
    public String questionId() {
        return "Q1066";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Item custom = getOrRegisterItem();
        ItemStack customStack = new ItemStack(custom);
        CompoundTag tag1 = new CompoundTag();
        tag1.putInt("Damage", -5);
        customStack.setTag(tag1);

        ItemStack stickStack = new ItemStack(Items.STICK);
        CompoundTag tag2 = new CompoundTag();
        tag2.putInt("Damage", -5);
        stickStack.setTag(tag2);

        JsonObject out = new JsonObject();
        out.addProperty("customDamageTag", customStack.getOrCreateTag().getInt("Damage"));
        out.addProperty("stickDamageTag", stickStack.getOrCreateTag().getInt("Damage"));
        ctx.recordReturn("ItemStack.setTag", out);
    }

    @SuppressWarnings("unchecked")
    private static Item getOrRegisterItem() {
        Item existing = ForgeRegistries.ITEMS.getValue(DAMAGEABLE_ITEM_ID);
        if (ForgeRegistries.ITEMS.containsKey(DAMAGEABLE_ITEM_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Item> itemReg = (ForgeRegistry<Item>) ForgeRegistries.ITEMS;
        MappedRegistry<Item> builtinItems = (MappedRegistry<Item>) (Object) BuiltInRegistries.ITEM;
        builtinItems.unfreeze();
        itemReg.unfreeze();
        try {
            Item item = new Item(new Item.Properties()) {
                @Override
                public boolean isDamageable(ItemStack stack) {
                    return true;
                }
            };
            Registry.register(builtinItems, DAMAGEABLE_ITEM_ID, item);
            return item;
        } finally {
            itemReg.freeze();
            builtinItems.freeze();
        }
    }
}
