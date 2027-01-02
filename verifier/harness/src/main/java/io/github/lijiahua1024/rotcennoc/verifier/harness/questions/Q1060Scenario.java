package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonArray;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.TextColor;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.GameType;
import net.minecraftforge.event.entity.player.ItemTooltipEvent;

import java.util.List;

/**
 * Question Q1060:
 * {@code net/minecraft/world/item/ItemStack#m_41651_} (getTooltipLines).
 *
 * <p>Covers Forge changes:
 * <ul>
 *   <li>#15.1: {@code withStyle(this.getRarity().getStyleModifier())}</li>
 *   <li>#16.1: {@code ForgeEventFactory.onItemTooltip(this, player, list, flag)}</li>
 * </ul>
 */
public final class Q1060Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q1060";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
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
            arr.add(entry);
        }
        out.add("lines", arr);
        ctx.recordReturn("ItemStack.getTooltipLines", out);
    }
}
