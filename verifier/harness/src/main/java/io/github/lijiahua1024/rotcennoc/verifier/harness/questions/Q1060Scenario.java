package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonArray;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.TextColor;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.Rarity;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.GameType;
import net.minecraftforge.event.entity.player.ItemTooltipEvent;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

import java.util.List;

/**
 * Question Q1060:
 * {@code net/minecraft/world/item/ItemStack#m_41651_} (getTooltipLines).
 *
 * <p>Covers Forge changes:
 * <ul>
 *   <li>#15.1: {@code withStyle(this.getRarity().getStyleModifier())} (verified with a custom
 *       {@link Rarity#create(String, java.util.function.UnaryOperator)} item registered after registry freeze)</li>
 *   <li>#16.1: {@code ForgeEventFactory.onItemTooltip(this, player, list, flag)}</li>
 * </ul>
 */
public final class Q1060Scenario implements QuestionScenario {
    private static final ResourceLocation CUSTOM_RARITY_ITEM_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1060_custom_rarity_item");

    @Override
    public String questionId() {
        return "Q1060";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Item customRarityItem = getOrRegisterCustomRarityItem();
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q1060Player", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);

        final String[] currentCase = new String[]{""};
        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((ItemTooltipEvent event) -> {
                JsonObject ev = new JsonObject();
                ev.addProperty("case", currentCase[0]);
                ev.addProperty("item", BuiltInRegistries.ITEM.getKey(event.getItemStack().getItem()).toString());
                ev.addProperty("hasPlayer", event.getEntity() != null);
                ev.addProperty("advanced", event.getFlags().isAdvanced());
                ev.addProperty("creative", event.getFlags().isCreative());
                ev.addProperty("incomingLineCount", event.getToolTip().size());
                ctx.recordEvent("ItemTooltipEvent", ev);
                event.getToolTip().add(Component.literal("q1060_appended_" + currentCase[0]));
            });

            // Catches #15.1: custom Rarity with UnaryOperator<Style> differs from Rarity#color (ChatFormatting.BLACK).
            currentCase[0] = "custom_rarity_style";
            recordTooltip(ctx, currentCase[0],
                    new ItemStack(customRarityItem).getTooltipLines(player, TooltipFlag.Default.NORMAL));

            currentCase[0] = "common_normal_player";
            recordTooltip(ctx, currentCase[0],
                    new ItemStack(Items.DIAMOND_SWORD).getTooltipLines(player, TooltipFlag.Default.NORMAL));

            currentCase[0] = "uncommon_normal_player";
            recordTooltip(ctx, currentCase[0],
                    new ItemStack(Items.NETHER_STAR).getTooltipLines(player, TooltipFlag.Default.NORMAL));

            currentCase[0] = "rare_advanced_null_player";
            recordTooltip(ctx, currentCase[0],
                    new ItemStack(Items.BEACON).getTooltipLines(null, TooltipFlag.Default.ADVANCED));

            currentCase[0] = "epic_custom_name";
            ItemStack custom = new ItemStack(Items.ENCHANTED_GOLDEN_APPLE);
            custom.setHoverName(Component.literal("Q1060CustomApple"));
            recordTooltip(ctx, currentCase[0],
                    custom.getTooltipLines(player, TooltipFlag.Default.NORMAL));
        }
    }

    @SuppressWarnings("unchecked")
    private static Item getOrRegisterCustomRarityItem() {
        Item existing = ForgeRegistries.ITEMS.getValue(CUSTOM_RARITY_ITEM_ID);
        if (ForgeRegistries.ITEMS.containsKey(CUSTOM_RARITY_ITEM_ID) && existing != null && existing != Items.AIR) {
            return existing;
        }
        Rarity customRarity = Rarity.create(
                "Q1060_CUSTOM_STYLE",
                style -> style.withColor(0x12AB34).withBold(true).withUnderlined(true));
        ForgeRegistry<Item> itemReg = (ForgeRegistry<Item>) ForgeRegistries.ITEMS;
        MappedRegistry<?> builtinItems = (MappedRegistry<?>) (Object) BuiltInRegistries.ITEM;
        builtinItems.unfreeze();
        itemReg.unfreeze();
        try {
            Item custom = new Item(new Item.Properties().rarity(customRarity));
            itemReg.register(CUSTOM_RARITY_ITEM_ID, custom);
            return custom;
        } finally {
            itemReg.freeze();
            builtinItems.freeze();
        }
    }

    private static void recordTooltip(ScenarioContext ctx, String caseName, List<Component> lines) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("lineCount", lines.size());
        JsonArray arr = new JsonArray();
        for (Component line : lines) {
            JsonObject entry = new JsonObject();
            entry.addProperty("text", line.getString());
            Style style = line.getStyle();
            TextColor color = style.getColor();
            if (color != null) {
                entry.addProperty("color", color.serialize());
            } else {
                entry.add("color", JsonNull.INSTANCE);
            }
            entry.addProperty("bold", style.isBold());
            entry.addProperty("italic", style.isItalic());
            entry.addProperty("underlined", style.isUnderlined());
            arr.add(entry);
        }
        out.add("lines", arr);
        ctx.recordReturn("ItemStack.getTooltipLines", out);
    }
}
