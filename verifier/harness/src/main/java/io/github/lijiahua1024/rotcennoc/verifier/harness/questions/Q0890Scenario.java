package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.monster.piglin.Piglin;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

/**
 * Q0890: {@code net/minecraft/world/entity/monster/piglin/Piglin#m_34785_} (holdInOffHand).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/monster/piglin/Piglin.java.patch#2.1}:
 * checking {@code stack.isPiglinCurrency()} instead of {@code stack.is(PiglinAi.BARTERING_ITEM)}.
 */
public final class Q0890Scenario implements QuestionScenario {
    private static final ResourceLocation CURRENCY_ITEM_ID =
            new ResourceLocation(TestMod.MOD_ID, "q0890_custom_currency");

    @Override
    public String questionId() {
        return "Q0890";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Item currency = getOrRegisterCurrencyItem();
        // Use a fresh Piglin per case so PersistenceRequired starts false for each holdInOffHand call.
        // Forge's currency branch calls setItemSlot + setGuaranteedDrop (PersistenceRequired stays false);
        // vanilla's else branch calls setItemSlotAndDropWhenKilled (sets PersistenceRequired = true).
        runCase(ctx, level, "custom_currency", new ItemStack(currency), currency);
        runCase(ctx, level, "gold_ingot", new ItemStack(Items.GOLD_INGOT), Items.GOLD_INGOT);
        runCase(ctx, level, "stick_non_currency", new ItemStack(Items.STICK), Items.STICK);
    }

    private static void runCase(ScenarioContext ctx, ServerLevel level, String caseName,
                                ItemStack stack, Item expected) {
        var piglin = new Piglin(EntityType.PIGLIN, level) {
            @Override
            public void holdInOffHand(ItemStack s) {
                super.holdInOffHand(s);
            }

            @Override
            public float getEquipmentDropChance(EquipmentSlot slot) {
                return super.getEquipmentDropChance(slot);
            }
        };
        piglin.setPos(QuestionArena.ORIGIN.getX() + 0.5, QuestionArena.ORIGIN.getY(), QuestionArena.ORIGIN.getZ() + 0.5);
        piglin.setNoAi(true);
        try {
            piglin.setItemSlot(EquipmentSlot.OFFHAND, ItemStack.EMPTY);
            piglin.setDropChance(EquipmentSlot.OFFHAND, 0.085f);
            piglin.holdInOffHand(stack);
            ItemStack offhand = piglin.getItemBySlot(EquipmentSlot.OFFHAND);
            boolean persistent = piglin.saveWithoutId(new CompoundTag()).getBoolean("PersistenceRequired");
            JsonObject out = new JsonObject();
            out.addProperty("case", caseName);
            out.addProperty("offhandMatches", offhand.is(expected));
            out.addProperty("offhandItem", BuiltInRegistries.ITEM.getKey(offhand.getItem()).toString());
            out.addProperty("dropChance", piglin.getEquipmentDropChance(EquipmentSlot.OFFHAND));
            out.addProperty("persistenceRequired", persistent);
            ctx.recordReturn("Piglin.holdInOffHand", out);
        } finally {
            piglin.discard();
        }
    }

    @SuppressWarnings("unchecked")
    private static Item getOrRegisterCurrencyItem() {
        Item existing = ForgeRegistries.ITEMS.getValue(CURRENCY_ITEM_ID);
        if (ForgeRegistries.ITEMS.containsKey(CURRENCY_ITEM_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Item> itemReg = (ForgeRegistry<Item>) ForgeRegistries.ITEMS;
        MappedRegistry<?> builtinItems = (MappedRegistry<?>) (Object) BuiltInRegistries.ITEM;
        builtinItems.unfreeze();
        itemReg.unfreeze();
        try {
            Item item = new Item(new Item.Properties()) {
                @Override
                public boolean isPiglinCurrency(ItemStack stack) {
                    return true;
                }
            };
            itemReg.register(CURRENCY_ITEM_ID, item);
            return item;
        } finally {
            itemReg.freeze();
            builtinItems.freeze();
        }
    }
}
