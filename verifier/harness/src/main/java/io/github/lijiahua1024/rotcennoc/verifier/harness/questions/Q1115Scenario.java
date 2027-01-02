package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.NonNullList;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingBookCategory;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.ShapedRecipe;

/**
 * Q1115: {@code net/minecraft/world/item/crafting/ShapedRecipe#m_142505_} (isIncomplete).
 *
 * <p>Covers {@code ShapedRecipe.java.patch#3.1}: calling
 * {@code ForgeHooks.hasNoElements(ingredient)} instead of
 * {@code ingredient.getItems().length == 0}.
 */
public final class Q1115Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q1115";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ItemStack emptyTagBarrier = new ItemStack(Items.BARRIER);
        emptyTagBarrier.setHoverName(Component.literal("Empty Tag: rotcennoc_testmod:q1115_empty"));

        ShapedRecipe barrierRecipe = new ShapedRecipe(
                new ResourceLocation(TestMod.MOD_ID, "q1115_barrier"),
                "",
                CraftingBookCategory.MISC,
                1,
                1,
                NonNullList.of(Ingredient.EMPTY, Ingredient.of(emptyTagBarrier)),
                new ItemStack(Items.STICK)
        );
        ShapedRecipe stoneRecipe = new ShapedRecipe(
                new ResourceLocation(TestMod.MOD_ID, "q1115_stone"),
                "",
                CraftingBookCategory.MISC,
                1,
                1,
                NonNullList.of(Ingredient.EMPTY, Ingredient.of(Items.STONE)),
                new ItemStack(Items.STICK)
        );
        ShapedRecipe emptyRecipe = new ShapedRecipe(
                new ResourceLocation(TestMod.MOD_ID, "q1115_empty"),
                "",
                CraftingBookCategory.MISC,
                1,
                1,
                NonNullList.of(Ingredient.EMPTY, Ingredient.EMPTY),
                new ItemStack(Items.STICK)
        );

        JsonObject out = new JsonObject();
        out.addProperty("emptyTagBarrierIncomplete", barrierRecipe.isIncomplete());
        out.addProperty("stoneIncomplete", stoneRecipe.isIncomplete());
        out.addProperty("allEmptyIncomplete", emptyRecipe.isIncomplete());
        ctx.recordReturn("ShapedRecipe.isIncomplete", out);
    }
}
