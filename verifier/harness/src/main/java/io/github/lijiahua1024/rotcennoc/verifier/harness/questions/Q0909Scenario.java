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
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

/**
 * Q0909: {@code net/minecraft/world/entity/player/Inventory#m_36065_} (getSuitableHotbarSlot).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/player/Inventory.java.patch#1.1}:
 * {@code if (!this.items.get(l).isNotReplaceableByPickAction(this.player, l))}.
 */
public final class Q0909Scenario implements QuestionScenario {
    private static final ResourceLocation PROTECTED_ITEM_ID =
            new ResourceLocation(TestMod.MOD_ID, "q0909_protected_item");

    @Override
    public String questionId() {
        return "Q0909";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Item protectedItem = getOrRegisterProtectedItem();
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q0909Player", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);
        Inventory inv = player.getInventory();
        try {
            // Fill all hotbar slots with plain stone; mark slot 0 with unenchanted protectedItem.
            for (int i = 0; i < 9; i++) {
                inv.setItem(i, new ItemStack(Items.STONE));
            }
            inv.selected = 0;
            inv.setItem(0, new ItemStack(protectedItem));

            // Forge skips slot 0 and chooses slot 1; vanilla sees slot 0 is not enchanted and chooses 0.
            int chosenProtected = inv.getSuitableHotbarSlot();
            JsonObject out1 = new JsonObject();
            out1.addProperty("case", "protected_slot_0");
            out1.addProperty("selectedSlot", chosenProtected);
            ctx.recordReturn("Inventory.getSuitableHotbarSlot", out1);

            // All plain items -> selects slot 0.
            inv.setItem(0, new ItemStack(Items.STONE));
            int chosenPlain = inv.getSuitableHotbarSlot();
            JsonObject out2 = new JsonObject();
            out2.addProperty("case", "all_plain");
            out2.addProperty("selectedSlot", chosenPlain);
            ctx.recordReturn("Inventory.getSuitableHotbarSlot", out2);
        } finally {
            inv.clearContent();
        }
    }

    @SuppressWarnings("unchecked")
    private static Item getOrRegisterProtectedItem() {
        Item existing = ForgeRegistries.ITEMS.getValue(PROTECTED_ITEM_ID);
        if (ForgeRegistries.ITEMS.containsKey(PROTECTED_ITEM_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Item> itemReg = (ForgeRegistry<Item>) ForgeRegistries.ITEMS;
        MappedRegistry<?> builtinItems = (MappedRegistry<?>) (Object) BuiltInRegistries.ITEM;
        builtinItems.unfreeze();
        itemReg.unfreeze();
        try {
            Item item = new Item(new Item.Properties()) {
                @Override
                public boolean isNotReplaceableByPickAction(ItemStack stack, Player player, int inventorySlot) {
                    return true;
                }
            };
            itemReg.register(PROTECTED_ITEM_ID, item);
            return item;
        } finally {
            itemReg.freeze();
            builtinItems.freeze();
        }
    }
}
