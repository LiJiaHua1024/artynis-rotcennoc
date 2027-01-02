package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.NbtJson;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.Holder;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.TagKey;
import net.minecraft.world.inventory.EnchantmentMenu;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraftforge.common.Tags;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Q0999: {@code net/minecraft/world/inventory/EnchantmentMenu#quickMoveStack(Player, int)}.
 *
 * <p>Covers {@code EnchantmentMenu.java.patch#3.1}: checking
 * {@link Tags.Items#ENCHANTING_FUELS} instead of {@code Items.LAPIS_LAZULI}.
 */
public final class Q0999Scenario implements QuestionScenario {
    @Override
    @SuppressWarnings("unchecked")
    public String questionId() {
        return "Q0999";
    }

    @Override
    @SuppressWarnings("unchecked")
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q0999Player", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);
        MappedRegistry<Item> itemReg = (MappedRegistry<Item>) BuiltInRegistries.ITEM;

        Map<TagKey<Item>, List<Holder<Item>>> origTags = new LinkedHashMap<>();
        itemReg.getTags().forEach(pair -> origTags.put(pair.getFirst(), pair.getSecond().stream().toList()));

        Map<TagKey<Item>, List<Holder<Item>>> updatedTags = new LinkedHashMap<>(origTags);
        List<Holder<Item>> fuels = new ArrayList<>(
                updatedTags.getOrDefault(Tags.Items.ENCHANTING_FUELS, List.of()));
        fuels.add(Items.EMERALD.builtInRegistryHolder());
        updatedTags.put(Tags.Items.ENCHANTING_FUELS, fuels);

        try {
            itemReg.bindTags(updatedTags);

            testMove(ctx, player, "custom_tag_fuel_emerald", new ItemStack(Items.EMERALD, 4));
            testMove(ctx, player, "vanilla_lapis_fuel", new ItemStack(Items.LAPIS_LAZULI, 4));
            testMove(ctx, player, "non_fuel_stick", new ItemStack(Items.STICK, 4));
            testMove(ctx, player, "enchantable_sword", new ItemStack(Items.IRON_SWORD, 1));
        } finally {
            player.getInventory().clearContent();
            itemReg.bindTags(origTags);
        }
    }

    private static void testMove(ScenarioContext ctx, ServerPlayer player, String caseName, ItemStack stack) {
        player.getInventory().clearContent();
        EnchantmentMenu menu = new EnchantmentMenu(1, player.getInventory());
        player.getInventory().setItem(0, stack);
        int menuSlot = -1;
        for (int i = 2; i < menu.slots.size(); i++) {
            if (menu.slots.get(i).container == player.getInventory()
                    && menu.slots.get(i).getContainerSlot() == 0) {
                menuSlot = i;
                break;
            }
        }
        ItemStack returned = menu.quickMoveStack(player, menuSlot);
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("menuSlot", menuSlot);
        out.add("returned", NbtJson.itemStack(returned));
        out.add("slot0", NbtJson.itemStack(menu.slots.get(0).getItem()));
        out.add("slot1", NbtJson.itemStack(menu.slots.get(1).getItem()));
        out.add("playerSlot0", NbtJson.itemStack(player.getInventory().getItem(0)));
        ctx.recordReturn("EnchantmentMenu.quickMoveStack", out);
    }
}
