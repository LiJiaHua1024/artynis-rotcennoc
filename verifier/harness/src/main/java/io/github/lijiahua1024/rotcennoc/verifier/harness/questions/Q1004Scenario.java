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
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

/**
 * Q1004: {@code net/minecraft/world/inventory/InventoryMenu#<init>}.
 *
 * <p>Covers {@code patches/net/minecraft/world/inventory/InventoryMenu.java.patch#1.1}:
 * armor slots check {@code ItemStack#canEquip(EquipmentSlot, Entity)} instead of {@code Mob.getEquipmentSlotForItem}.
 */
public final class Q1004Scenario implements QuestionScenario {
    private static final ResourceLocation HEAD_ITEM_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1004_head_equippable");

    @Override
    public String questionId() {
        return "Q1004";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Item headItem = getOrRegisterHeadItem();
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q1004Player", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);
        InventoryMenu menu = player.inventoryMenu;

        // Slot 5 = HEAD, Slot 6 = CHEST.
        record(ctx, "custom_head_slot", menu.slots.get(5).mayPlace(new ItemStack(headItem)));
        record(ctx, "custom_chest_slot", menu.slots.get(6).mayPlace(new ItemStack(headItem)));
        record(ctx, "iron_helmet_head_slot", menu.slots.get(5).mayPlace(new ItemStack(Items.IRON_HELMET)));
        record(ctx, "stick_head_slot", menu.slots.get(5).mayPlace(new ItemStack(Items.STICK)));
    }

    private static void record(ScenarioContext ctx, String caseName, boolean allowed) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("mayPlace", allowed);
        ctx.recordReturn("InventoryMenu.armorSlot.mayPlace", out);
    }

    @SuppressWarnings("unchecked")
    private static Item getOrRegisterHeadItem() {
        Item existing = ForgeRegistries.ITEMS.getValue(HEAD_ITEM_ID);
        if (ForgeRegistries.ITEMS.containsKey(HEAD_ITEM_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Item> itemReg = (ForgeRegistry<Item>) ForgeRegistries.ITEMS;
        MappedRegistry<?> builtinItems = (MappedRegistry<?>) (Object) BuiltInRegistries.ITEM;
        builtinItems.unfreeze();
        itemReg.unfreeze();
        try {
            Item item = new Item(new Item.Properties()) {
                @Override
                public boolean canEquip(ItemStack stack, EquipmentSlot armorType, Entity entity) {
                    return armorType == EquipmentSlot.HEAD;
                }
            };
            itemReg.register(HEAD_ITEM_ID, item);
            return item;
        } finally {
            itemReg.freeze();
            builtinItems.freeze();
        }
    }
}
