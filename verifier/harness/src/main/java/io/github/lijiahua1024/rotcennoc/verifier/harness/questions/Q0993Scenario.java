package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.NbtJson;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.inventory.BrewingStandMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;

/**
 * Q0993: {@code net/minecraft/world/inventory/BrewingStandMenu#m_7648_} (quickMoveStack).
 *
 * <p>Covers {@code patches/net/minecraft/world/inventory/BrewingStandMenu.java.patch#1.1}:
 * drops the {@code itemstack.getCount() == 1} restriction when shift-clicking potion inputs.
 */
public final class Q0993Scenario implements QuestionScenario {
    private static final int MAIN_INV_FIRST_SLOT = 5;
    private static final int HOTBAR_FIRST_SLOT = 32;

    @Override
    public String questionId() {
        return "Q0993";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q0993Player", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);
        try {
            runCase(ctx, player, "potion_stack_2", new ItemStack(Items.GLASS_BOTTLE, 2));
            runCase(ctx, player, "potion_stack_1", new ItemStack(Items.GLASS_BOTTLE, 1));
            runCase(ctx, player, "ingredient", new ItemStack(Items.NETHER_WART, 1));
            runCase(ctx, player, "fuel", new ItemStack(Items.BLAZE_POWDER, 1));
            runCase(ctx, player, "other_item", new ItemStack(Items.COBBLESTONE, 2));
        } finally {
            player.getInventory().clearContent();
        }
    }

    private static void runCase(ScenarioContext ctx, ServerPlayer player, String caseName, ItemStack input) {
        player.getInventory().clearContent();
        BrewingStandMenu menu = new BrewingStandMenu(0, player.getInventory());
        menu.getSlot(MAIN_INV_FIRST_SLOT).set(input);
        ItemStack returned = menu.quickMoveStack(player, MAIN_INV_FIRST_SLOT);

        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.add("returned", NbtJson.itemStack(returned));
        JsonArray standSlots = new JsonArray();
        for (int i = 0; i < 5; i++) {
            standSlots.add(NbtJson.itemStack(menu.getSlot(i).getItem()));
        }
        out.add("standSlots", standSlots);
        out.add("sourceSlot", NbtJson.itemStack(menu.getSlot(MAIN_INV_FIRST_SLOT).getItem()));
        out.add("hotbarSlot0", NbtJson.itemStack(menu.getSlot(HOTBAR_FIRST_SLOT).getItem()));
        ctx.recordReturn("BrewingStandMenu.quickMoveStack", out);
    }
}
