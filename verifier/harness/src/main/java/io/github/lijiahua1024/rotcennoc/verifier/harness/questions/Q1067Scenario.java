package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.MappedRegistry;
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
 * Q1067: {@code net/minecraft/world/item/ItemStack#m_41763_} (isDamageableItem).
 *
 * <p>Covers {@code patches/net/minecraft/world/item/ItemStack.java.patch#8.1}:
 * delegates damageability to {@code Item#isDamageable(ItemStack)} instead of {@code getMaxDamage() > 0}.
 */
public final class Q1067Scenario implements QuestionScenario {
    private static final ResourceLocation DAMAGEABLE_ITEM_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1067_damageable_item");

    @Override
    public String questionId() {
        return "Q1067";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Item damageableItem = getOrRegisterDamageableItem();

        // Case 1: maxDamage=0 item whose isDamageable(ItemStack) returns true -> Forge true, vanilla false.
        record(ctx, "custom_damageable", new ItemStack(damageableItem));

        // Case 2: same item marked Unbreakable -> false.
        ItemStack unbreakable = new ItemStack(damageableItem);
        CompoundTag tag = new CompoundTag();
        tag.putBoolean("Unbreakable", true);
        unbreakable.setTag(tag);
        record(ctx, "custom_unbreakable", unbreakable);

        // Case 3: empty stack -> false.
        record(ctx, "empty", ItemStack.EMPTY);

        // Case 4: non-damageable vanilla item -> false.
        record(ctx, "stick", new ItemStack(Items.STICK));
    }

    private static void record(ScenarioContext ctx, String caseName, ItemStack stack) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("damageable", stack.isDamageableItem());
        ctx.recordReturn("ItemStack.isDamageableItem", out);
    }

    @SuppressWarnings("unchecked")
    private static Item getOrRegisterDamageableItem() {
        Item existing = ForgeRegistries.ITEMS.getValue(DAMAGEABLE_ITEM_ID);
        if (ForgeRegistries.ITEMS.containsKey(DAMAGEABLE_ITEM_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Item> itemReg = (ForgeRegistry<Item>) ForgeRegistries.ITEMS;
        MappedRegistry<?> builtinItems = (MappedRegistry<?>) (Object) BuiltInRegistries.ITEM;
        builtinItems.unfreeze();
        itemReg.unfreeze();
        try {
            Item item = new Item(new Item.Properties()) {
                @Override
                public boolean isDamageable(ItemStack stack) {
                    return true;
                }
            };
            itemReg.register(DAMAGEABLE_ITEM_ID, item);
            return item;
        } finally {
            itemReg.freeze();
            builtinItems.freeze();
        }
    }
}
