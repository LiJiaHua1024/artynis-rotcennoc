package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestCounterCapability;
import io.github.lijiahua1024.rotcennoc.testmod.TestHooks;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraftforge.common.capabilities.ICapabilityProvider;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

/**
 * Q0851: {@code net/minecraft/world/entity/item/ItemEntity#m_32026_} (areMergable).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/item/ItemEntity.java.patch#8.1}:
 * {@code else if (!a.areCapsCompatible(b)) return false;}.
 */
public final class Q0851Scenario implements QuestionScenario {
    private static final ResourceLocation STACKABLE_CAP_ITEM_ID =
            new ResourceLocation(TestMod.MOD_ID, "q0851_stackable_cap_item");

    @Override
    public String questionId() {
        return "Q0851";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Item capItem = getOrRegisterStackableCapItem();
        int prev = TestHooks.defaultItemCapValue;
        try {
            ItemStack cap1 = new ItemStack(capItem, 1);
            cap1.getCapability(TestCounterCapability.CAPABILITY).ifPresent(c -> c.setValue(1));
            ItemStack cap2a = new ItemStack(capItem, 1);
            cap2a.getCapability(TestCounterCapability.CAPABILITY).ifPresent(c -> c.setValue(2));
            ItemStack cap2b = new ItemStack(capItem, 1);
            cap2b.getCapability(TestCounterCapability.CAPABILITY).ifPresent(c -> c.setValue(2));

            record(ctx, "different_caps", ItemEntity.areMergable(cap1, cap2a));
            record(ctx, "same_caps", ItemEntity.areMergable(cap2a, cap2b));
            record(ctx, "vanilla_same_item", ItemEntity.areMergable(new ItemStack(Items.APPLE, 1), new ItemStack(Items.APPLE, 1)));
            record(ctx, "vanilla_different_item", ItemEntity.areMergable(new ItemStack(Items.APPLE, 1), new ItemStack(Items.BREAD, 1)));
        } finally {
            TestHooks.defaultItemCapValue = prev;
        }
    }

    private static void record(ScenarioContext ctx, String caseName, boolean mergable) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("mergable", mergable);
        ctx.recordReturn("ItemEntity.areMergable", out);
    }

    @SuppressWarnings("unchecked")
    private static Item getOrRegisterStackableCapItem() {
        Item existing = ForgeRegistries.ITEMS.getValue(STACKABLE_CAP_ITEM_ID);
        if (ForgeRegistries.ITEMS.containsKey(STACKABLE_CAP_ITEM_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Item> itemReg = (ForgeRegistry<Item>) ForgeRegistries.ITEMS;
        MappedRegistry<?> builtinItems = (MappedRegistry<?>) (Object) BuiltInRegistries.ITEM;
        builtinItems.unfreeze();
        itemReg.unfreeze();
        try {
            Item item = new Item(new Item.Properties().stacksTo(64)) {
                @Override
                public ICapabilityProvider initCapabilities(ItemStack stack, CompoundTag nbt) {
                    return new TestCounterCapability.Provider(TestHooks.defaultItemCapValue);
                }
            };
            itemReg.register(STACKABLE_CAP_ITEM_ID, item);
            return item;
        } finally {
            itemReg.freeze();
            builtinItems.freeze();
        }
    }
}
