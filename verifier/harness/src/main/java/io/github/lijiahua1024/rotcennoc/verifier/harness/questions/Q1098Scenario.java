package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.NbtJson;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.NonNullList;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.inventory.CraftingContainer;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.inventory.TransientCraftingContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.BannerDuplicateRecipe;
import net.minecraft.world.item.crafting.CraftingBookCategory;
import net.minecraft.world.level.GameType;

/**
 * Q1098: {@code net/minecraft/world/item/crafting/BannerDuplicateRecipe#m_7457_} (getRemainingItems).
 *
 * <p>Covers {@code patches/net/minecraft/world/item/crafting/BannerDuplicateRecipe.java.patch#1.1}:
 * using stack-sensitive {@code hasCraftingRemainingItem()} / {@code getCraftingRemainingItem()}.
 */
public final class Q1098Scenario implements QuestionScenario {
    private static final ResourceLocation RECIPE_ID = new ResourceLocation(TestMod.MOD_ID, "q1098_banner_dup");

    @Override
    public String questionId() {
        return "Q1098";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q1098Player", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);
        CraftingContainer container = new TransientCraftingContainer(new CraftingMenu(1, player.getInventory()), 2, 2);
        ItemStack fuelItem = new ItemStack(TestMod.TEST_FUEL_REMAINDER_ITEM.get());
        fuelItem.getOrCreateTag().putString("rem_tag", "q1098_marker");
        container.setItem(0, fuelItem);
        container.setItem(1, new ItemStack(Items.STICK));

        BannerDuplicateRecipe recipe = new BannerDuplicateRecipe(RECIPE_ID, CraftingBookCategory.MISC);
        NonNullList<ItemStack> remaining = recipe.getRemainingItems(container);
        JsonObject out = new JsonObject();
        out.add("slot0", NbtJson.itemStack(remaining.get(0)));
        out.add("slot1", NbtJson.itemStack(remaining.get(1)));
        ctx.recordReturn("BannerDuplicateRecipe.getRemainingItems", out);
    }
}
