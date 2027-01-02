package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.NonNullList;
import net.minecraft.core.RegistryAccess;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.ItemTags;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.Level;
import net.minecraftforge.common.crafting.AbstractIngredient;
import net.minecraftforge.common.crafting.IIngredientSerializer;

/**
 * Q1108: {@code net/minecraft/world/item/crafting/Recipe#isIncomplete}.
 *
 * <p>Covers {@code Recipe.java.patch#2.1}: delegating to {@code ForgeHooks.hasNoElements(ingredient)}
 * instead of checking {@code ingredient.getItems().length == 0}.
 */
public final class Q1108Scenario implements QuestionScenario {
    private static final ResourceLocation RECIPE_ID = new ResourceLocation(TestMod.MOD_ID, "q1108_dummy");

    @Override
    public String questionId() {
        return "Q1108";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Ingredient emptyItemsButNotEmpty = new AbstractIngredient() {
            @Override
            public ItemStack[] getItems() {
                return new ItemStack[0];
            }

            @Override
            public boolean isEmpty() {
                return false;
            }

            @Override
            public boolean isSimple() {
                return false;
            }

            @Override
            public IIngredientSerializer<? extends Ingredient> getSerializer() {
                return null;
            }

            @Override
            public JsonElement toJson() {
                return new JsonObject();
            }
        };

        Ingredient nonEmptyItemsButEmpty = new AbstractIngredient() {
            @Override
            public ItemStack[] getItems() {
                return new ItemStack[]{new ItemStack(Items.STICK)};
            }

            @Override
            public boolean isEmpty() {
                return true;
            }

            @Override
            public boolean isSimple() {
                return false;
            }

            @Override
            public IIngredientSerializer<? extends Ingredient> getSerializer() {
                return null;
            }

            @Override
            public JsonElement toJson() {
                return new JsonObject();
            }
        };

        Ingredient emptyStackArray = new AbstractIngredient() {
            @Override
            public ItemStack[] getItems() {
                return new ItemStack[]{ItemStack.EMPTY};
            }

            @Override
            public boolean isEmpty() {
                return false;
            }

            @Override
            public boolean isSimple() {
                return false;
            }

            @Override
            public IIngredientSerializer<? extends Ingredient> getSerializer() {
                return null;
            }

            @Override
            public JsonElement toJson() {
                return new JsonObject();
            }
        };

        Ingredient emptyTagIngredient = Ingredient.of(ItemTags.create(new ResourceLocation(TestMod.MOD_ID, "q1108_empty_tag")));

        recordCase(ctx, "no_ingredients", NonNullList.create());
        recordCase(ctx, "vanilla_stick", NonNullList.of(Ingredient.EMPTY, Ingredient.of(Items.STICK)));
        recordCase(ctx, "custom_empty_items_not_empty", NonNullList.of(Ingredient.EMPTY, emptyItemsButNotEmpty));
        recordCase(ctx, "custom_items_but_empty", NonNullList.of(Ingredient.EMPTY, nonEmptyItemsButEmpty));
        recordCase(ctx, "custom_empty_stack_array", NonNullList.of(Ingredient.EMPTY, emptyStackArray));
        recordCase(ctx, "empty_tag_ingredient", NonNullList.of(Ingredient.EMPTY, emptyTagIngredient));
    }

    private static void recordCase(ScenarioContext ctx, String caseName, NonNullList<Ingredient> ingredients) {
        Recipe<Container> recipe = new Recipe<>() {
            @Override
            public boolean matches(Container container, Level level) {
                return false;
            }

            @Override
            public ItemStack assemble(Container container, RegistryAccess registryAccess) {
                return ItemStack.EMPTY;
            }

            @Override
            public boolean canCraftInDimensions(int width, int height) {
                return true;
            }

            @Override
            public ItemStack getResultItem(RegistryAccess registryAccess) {
                return ItemStack.EMPTY;
            }

            @Override
            public ResourceLocation getId() {
                return RECIPE_ID;
            }

            @Override
            public RecipeSerializer<?> getSerializer() {
                return null;
            }

            @Override
            public RecipeType<?> getType() {
                return RecipeType.CRAFTING;
            }

            @Override
            public NonNullList<Ingredient> getIngredients() {
                return ingredients;
            }
        };
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("incomplete", recipe.isIncomplete());
        ctx.recordReturn("Recipe.isIncomplete", out);
    }
}
