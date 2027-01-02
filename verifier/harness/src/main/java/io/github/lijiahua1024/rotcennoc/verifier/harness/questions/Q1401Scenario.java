package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.NbtJson;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CookingBookCategory;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeManager;
import net.minecraft.world.item.crafting.SmeltingRecipe;
import net.minecraft.world.level.storage.loot.LootContext;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.functions.LootItemFunction;
import net.minecraft.world.level.storage.loot.functions.SmeltItemFunction;
import net.minecraft.world.level.storage.loot.parameters.LootContextParamSets;

import java.util.ArrayList;
import java.util.List;

/**
 * Q1401: {@code net/minecraft/world/level/storage/loot/functions/SmeltItemFunction#m_7372_} (run).
 *
 * <p>Covers {@code patches/net/minecraft/world/level/storage/loot/functions/SmeltItemFunction.java.patch#1.1}:
 * multiplying input stack count by the smelting recipe's result count instead of ignoring result count.
 */
public final class Q1401Scenario implements QuestionScenario {
    private static final ResourceLocation MULTI_RECIPE_ID = new ResourceLocation(TestMod.MOD_ID, "q1401_multi_smelt");

    @Override
    public String questionId() {
        return "Q1401";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        RecipeManager recipeManager = level.getRecipeManager();
        List<Recipe<?>> originalRecipes = new ArrayList<>(recipeManager.getRecipes());
        try {
            List<Recipe<?>> augmented = new ArrayList<>(originalRecipes);
            augmented.add(new SmeltingRecipe(
                    MULTI_RECIPE_ID,
                    "",
                    CookingBookCategory.MISC,
                    Ingredient.of(Items.STICK),
                    new ItemStack(Items.CHARCOAL, 3),
                    0.1f,
                    200
            ));
            recipeManager.replaceRecipes(augmented);

            LootItemFunction smeltFn = SmeltItemFunction.smelted().build();
            LootParams params = new LootParams.Builder(level).create(LootContextParamSets.EMPTY);
            LootContext lootContext = new LootContext.Builder(params).withOptionalRandomSeed(seed).create(null);

            recordResult(ctx, "multi_result_single_input",
                    smeltFn.apply(new ItemStack(Items.STICK, 1), lootContext));
            recordResult(ctx, "multi_result_double_input",
                    smeltFn.apply(new ItemStack(Items.STICK, 2), lootContext));
            recordResult(ctx, "vanilla_single_result",
                    smeltFn.apply(new ItemStack(Items.BEEF, 2), lootContext));
            recordResult(ctx, "empty_input",
                    smeltFn.apply(ItemStack.EMPTY, lootContext));
        } finally {
            recipeManager.replaceRecipes(originalRecipes);
        }
    }

    private static void recordResult(ScenarioContext ctx, String caseName, ItemStack output) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.add("output", NbtJson.itemStack(output));
        ctx.recordReturn("SmeltItemFunction.run", out);
    }
}
