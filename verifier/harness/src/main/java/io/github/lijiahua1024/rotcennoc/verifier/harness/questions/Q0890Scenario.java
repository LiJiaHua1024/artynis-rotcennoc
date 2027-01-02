package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.registries.BuiltInRegistries;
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
        var piglin = new Piglin(EntityType.PIGLIN, level) {
            @Override
            public void holdInOffHand(ItemStack stack) {
                super.holdInOffHand(stack);
            }

            @Override
            public float getEquipmentDropChance(EquipmentSlot slot) {
                return super.getEquipmentDropChance(slot);
            }
        };
        piglin.setPos(QuestionArena.ORIGIN.getX() + 0.5, QuestionArena.ORIGIN.getY(), QuestionArena.ORIGIN.getZ() + 0.5);
        piglin.setNoAi(true);
        try {
            // Case 1: custom currency item (not gold ingot) -> Forge equips to offhand with drop chance 2.0f.
            piglin.setItemSlot(EquipmentSlot.OFFHAND, ItemStack.EMPTY);
            piglin.setDropChance(EquipmentSlot.OFFHAND, 0.085f);
            piglin.holdInOffHand(new ItemStack(currency));
            record(ctx, "custom_currency", piglin.getItemBySlot(EquipmentSlot.OFFHAND), currency,
                    piglin.getEquipmentDropChance(EquipmentSlot.OFFHAND));

            // Case 2: vanilla gold ingot.
            piglin.setItemSlot(EquipmentSlot.OFFHAND, ItemStack.EMPTY);
            piglin.setDropChance(EquipmentSlot.OFFHAND, 0.085f);
            piglin.holdInOffHand(new ItemStack(Items.GOLD_INGOT));
            record(ctx, "gold_ingot", piglin.getItemBySlot(EquipmentSlot.OFFHAND), Items.GOLD_INGOT,
                    piglin.getEquipmentDropChance(EquipmentSlot.OFFHAND));

            // Case 3: non-currency item.
            piglin.setItemSlot(EquipmentSlot.OFFHAND, ItemStack.EMPTY);
            piglin.setDropChance(EquipmentSlot.OFFHAND, 0.085f);
            piglin.holdInOffHand(new ItemStack(Items.STICK));
            record(ctx, "stick_non_currency", piglin.getItemBySlot(EquipmentSlot.OFFHAND), Items.STICK,
                    piglin.getEquipmentDropChance(EquipmentSlot.OFFHAND));
        } finally {
            piglin.discard();
        }
    }

    private static void record(ScenarioContext ctx, String caseName, ItemStack offhand, Item expected,
                               float dropChance) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("offhandMatches", offhand.is(expected));
        out.addProperty("offhandItem", BuiltInRegistries.ITEM.getKey(offhand.getItem()).toString());
        out.addProperty("dropChance", dropChance);
        ctx.recordReturn("Piglin.holdInOffHand", out);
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
