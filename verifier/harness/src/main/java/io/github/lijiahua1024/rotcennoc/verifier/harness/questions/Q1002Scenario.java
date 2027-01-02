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
import net.minecraft.world.inventory.GrindstoneMenu;
import net.minecraft.world.item.EnchantedBookItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.EnchantmentInstance;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.GameType;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

/**
 * Q1002: {@code net/minecraft/world/inventory/GrindstoneMenu#m_39590_} (mergeEnchants).
 *
 * <p>Covers {@code patches/net/minecraft/world/inventory/GrindstoneMenu.java.patch#8.1}:
 * checking {@code EnchantmentHelper.getTagEnchantmentLevel(enchantment, stack) == 0} instead of
 * {@code EnchantmentHelper.getItemEnchantmentLevel(enchantment, stack) == 0} when merging curses.
 */
public final class Q1002Scenario implements QuestionScenario {
    private static final ResourceLocation CUSTOM_ITEM_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1002_virtual_curse_item");

    @Override
    public String questionId() {
        return "Q1002";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Item customItem = getOrRegisterCustomCurseItem();
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q1002Player", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);

        ItemStack curseBook = EnchantedBookItem.createForEnchantment(
                new EnchantmentInstance(Enchantments.BINDING_CURSE, 1));
        ItemStack unbreakingBook = EnchantedBookItem.createForEnchantment(
                new EnchantmentInstance(Enchantments.UNBREAKING, 2));

        // Case 1: virtual curse via IForgeItem#getEnchantmentLevel (not in NBT tag).
        // Forge checks tag level (0) -> merges curse into output tag; revert sees 1 -> skips.
        runCase(ctx, player, "virtual_curse_with_curse_book",
                new ItemStack(customItem), curseBook.copy());

        // Case 2: real NBT curse already present -> tag level is 1 (false branch).
        ItemStack taggedCurse = new ItemStack(Items.IRON_HELMET);
        taggedCurse.enchant(Enchantments.BINDING_CURSE, 1);
        runCase(ctx, player, "nbt_curse_with_curse_book", taggedCurse, curseBook.copy());

        // Case 3: non-curse enchantment on book -> stripped by grindstone.
        runCase(ctx, player, "plain_helmet_with_unbreaking_book",
                new ItemStack(Items.IRON_HELMET), unbreakingBook.copy());
    }

    private static void runCase(ScenarioContext ctx, ServerPlayer player, String caseName,
                                ItemStack slot0, ItemStack slot1) {
        GrindstoneMenu menu = new GrindstoneMenu(1, player.getInventory());
        menu.getSlot(0).set(slot0);
        menu.getSlot(1).set(slot1);
        menu.slotsChanged(menu.getSlot(0).container);
        ItemStack result = menu.getSlot(2).getItem();
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("empty", result.isEmpty());
        out.addProperty("bindingCurseTagLevel",
                EnchantmentHelper.getTagEnchantmentLevel(Enchantments.BINDING_CURSE, result));
        out.addProperty("unbreakingTagLevel",
                EnchantmentHelper.getTagEnchantmentLevel(Enchantments.UNBREAKING, result));
        ctx.recordReturn("GrindstoneMenu.mergeEnchants", out);
    }

    @SuppressWarnings("unchecked")
    private static Item getOrRegisterCustomCurseItem() {
        Item existing = ForgeRegistries.ITEMS.getValue(CUSTOM_ITEM_ID);
        if (ForgeRegistries.ITEMS.containsKey(CUSTOM_ITEM_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Item> itemReg = (ForgeRegistry<Item>) ForgeRegistries.ITEMS;
        MappedRegistry<?> builtinItems = (MappedRegistry<?>) (Object) BuiltInRegistries.ITEM;
        builtinItems.unfreeze();
        itemReg.unfreeze();
        try {
            Item custom = new Item(new Item.Properties().durability(100)) {
                @Override
                public int getEnchantmentLevel(ItemStack stack, Enchantment enchantment) {
                    if (enchantment == Enchantments.BINDING_CURSE) {
                        return 1;
                    }
                    return super.getEnchantmentLevel(stack, enchantment);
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
