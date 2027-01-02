package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.GameType;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

import java.util.List;

/**
 * Q1057: {@code net/minecraft/world/item/ItemStack#getHideFlags}.
 *
 * <p>Covers {@code ItemStack.java.patch#17.1}: falling back to
 * {@code this.getItem().getDefaultTooltipHideFlags(this)} when no {@code HideFlags} NBT tag is present.
 */
public final class Q1057Scenario implements QuestionScenario {
    private static final ResourceLocation CUSTOM_HIDE_ITEM_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1057_hide_flags_item");

    @Override
    public String questionId() {
        return "Q1057";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Item custom = getOrRegisterCustomItem();
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q1057Player", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);

        // No explicit HideFlags NBT -> Forge hides enchantments via getDefaultTooltipHideFlags.
        ItemStack defaultHidden = new ItemStack(custom);
        defaultHidden.enchant(Enchantments.UNBREAKING, 1);
        recordTooltip(ctx, player, "no_hideflags_nbt", defaultHidden);

        // Explicit HideFlags=0 -> overrides getDefaultTooltipHideFlags and shows enchantments.
        ItemStack explicitZero = new ItemStack(custom);
        explicitZero.enchant(Enchantments.UNBREAKING, 1);
        explicitZero.getOrCreateTag().putInt("HideFlags", 0);
        recordTooltip(ctx, player, "explicit_hideflags_zero", explicitZero);
    }

    private static void recordTooltip(ScenarioContext ctx, ServerPlayer player, String caseName, ItemStack stack) {
        List<Component> lines = stack.getTooltipLines(player, TooltipFlag.NORMAL);
        JsonArray arr = new JsonArray();
        boolean hasUnbreaking = false;
        for (Component line : lines) {
            String text = line.getString();
            arr.add(text);
            if (text.toLowerCase(java.util.Locale.ROOT).contains("unbreaking")) {
                hasUnbreaking = true;
            }
        }
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("lineCount", lines.size());
        out.addProperty("hasUnbreaking", hasUnbreaking);
        out.add("lines", arr);
        ctx.recordReturn("ItemStack.getHideFlags", out);
    }

    @SuppressWarnings("unchecked")
    private static Item getOrRegisterCustomItem() {
        Item existing = ForgeRegistries.ITEMS.getValue(CUSTOM_HIDE_ITEM_ID);
        if (ForgeRegistries.ITEMS.containsKey(CUSTOM_HIDE_ITEM_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Item> itemReg = (ForgeRegistry<Item>) ForgeRegistries.ITEMS;
        MappedRegistry<?> builtinItems = (MappedRegistry<?>) (Object) BuiltInRegistries.ITEM;
        builtinItems.unfreeze();
        itemReg.unfreeze();
        try {
            Item custom = new Item(new Item.Properties().stacksTo(1)) {
                @Override
                public int getDefaultTooltipHideFlags(ItemStack stack) {
                    return ItemStack.TooltipPart.ENCHANTMENTS.getMask();
                }
            };
            itemReg.register(CUSTOM_HIDE_ITEM_ID, custom);
            return custom;
        } finally {
            itemReg.freeze();
            builtinItems.freeze();
        }
    }
}
