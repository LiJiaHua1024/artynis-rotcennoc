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
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

/**
 * Q0719: {@code net/minecraft/world/entity/LivingEntity#m_147233_} (getEquipmentSlotForItem).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/LivingEntity.java.patch#64.1}:
 * checking {@code stack.getEquipmentSlot()} before falling back to {@code Equipable.get(stack)}.
 */
public final class Q0719Scenario implements QuestionScenario {
    private static final ResourceLocation CUSTOM_ITEM_ID =
            new ResourceLocation(TestMod.MOD_ID, "q0719_chest_slot_item");

    @Override
    public String questionId() {
        return "Q0719";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Item customChestItem = getOrRegisterChestSlotItem();
        recordSlot(ctx, "custom_chest_slot", LivingEntity.getEquipmentSlotForItem(new ItemStack(customChestItem)));
        recordSlot(ctx, "vanilla_stick", LivingEntity.getEquipmentSlotForItem(new ItemStack(Items.STICK)));
        recordSlot(ctx, "vanilla_iron_helmet", LivingEntity.getEquipmentSlotForItem(new ItemStack(Items.IRON_HELMET)));
    }

    private static void recordSlot(ScenarioContext ctx, String caseName, EquipmentSlot slot) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("slot", slot.name());
        ctx.recordReturn("LivingEntity.getEquipmentSlotForItem", out);
    }

    @SuppressWarnings("unchecked")
    private static Item getOrRegisterChestSlotItem() {
        Item existing = ForgeRegistries.ITEMS.getValue(CUSTOM_ITEM_ID);
        if (ForgeRegistries.ITEMS.containsKey(CUSTOM_ITEM_ID) && existing instanceof ChestSlotItem) {
            return existing;
        }
        ForgeRegistry<Item> itemReg = (ForgeRegistry<Item>) ForgeRegistries.ITEMS;
        MappedRegistry<?> builtinItems = (MappedRegistry<?>) (Object) BuiltInRegistries.ITEM;
        builtinItems.unfreeze();
        itemReg.unfreeze();
        try {
            Item custom = new ChestSlotItem(new Item.Properties());
            itemReg.register(CUSTOM_ITEM_ID, custom);
            return custom;
        } finally {
            itemReg.freeze();
            builtinItems.freeze();
        }
    }

    private static final class ChestSlotItem extends Item {
        private ChestSlotItem(Item.Properties properties) {
            super(properties);
        }

        @Override
        public EquipmentSlot getEquipmentSlot(ItemStack stack) {
            return EquipmentSlot.CHEST;
        }
    }
}
