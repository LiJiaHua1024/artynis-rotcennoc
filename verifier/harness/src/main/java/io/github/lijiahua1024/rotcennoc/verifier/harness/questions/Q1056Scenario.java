package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.ChatFormatting;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Rarity;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

/**
 * Q1056: {@code net/minecraft/world/item/ItemStack#m_41611_} (getDisplayName).
 *
 * <p>Covers {@code patches/net/minecraft/world/item/ItemStack.java.patch#19.1}:
 * applying {@code getRarity().getStyleModifier()} instead of {@code getRarity().color}.
 */
public final class Q1056Scenario implements QuestionScenario {
    private static final String RARITY_NAME = "Q1056_BOLD_AQUA";
    private static final ResourceLocation CUSTOM_ITEM_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1056_custom_rarity_item");

    @Override
    public String questionId() {
        return "Q1056";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Item customItem = getOrRegisterCustomItem();
        ItemStack customStack = new ItemStack(customItem);
        ItemStack renamedStack = new ItemStack(customItem);
        renamedStack.setHoverName(Component.literal("CustomName"));

        recordName(ctx, "custom_rarity", customStack.getDisplayName());
        recordName(ctx, "custom_rarity_renamed", renamedStack.getDisplayName());
        recordName(ctx, "empty_stack", ItemStack.EMPTY.getDisplayName());
    }

    private static void recordName(ScenarioContext ctx, String caseName, Component displayName) {
        Style style = displayName.getStyle();
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("bold", style.isBold());
        out.addProperty("color", style.getColor() == null ? "null" : style.getColor().serialize());
        out.addProperty("text", displayName.getString());
        ctx.recordReturn("ItemStack.getDisplayName", out);
    }

    private static Rarity getOrCreateRarity() {
        for (Rarity r : Rarity.values()) {
            if (RARITY_NAME.equals(r.name())) {
                return r;
            }
        }
        return Rarity.create(RARITY_NAME, style -> style.withBold(true).withColor(ChatFormatting.AQUA));
    }

    @SuppressWarnings("unchecked")
    private static Item getOrRegisterCustomItem() {
        Item existing = ForgeRegistries.ITEMS.getValue(CUSTOM_ITEM_ID);
        if (ForgeRegistries.ITEMS.containsKey(CUSTOM_ITEM_ID) && existing != null) {
            return existing;
        }
        Rarity customRarity = getOrCreateRarity();
        ForgeRegistry<Item> itemReg = (ForgeRegistry<Item>) ForgeRegistries.ITEMS;
        MappedRegistry<?> builtinItems = (MappedRegistry<?>) (Object) BuiltInRegistries.ITEM;
        builtinItems.unfreeze();
        itemReg.unfreeze();
        try {
            Item custom = new Item(new Item.Properties()) {
                @Override
                public Rarity getRarity(ItemStack stack) {
                    return customRarity;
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
