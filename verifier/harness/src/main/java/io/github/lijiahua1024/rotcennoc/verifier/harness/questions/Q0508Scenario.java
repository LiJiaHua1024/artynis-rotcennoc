package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.NonNullList;
import net.minecraft.core.RegistryAccess;
import net.minecraft.recipebook.PlaceRecipe;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.Level;
import net.minecraftforge.common.crafting.IShapedRecipe;

import java.util.Iterator;
import java.util.List;

/**
 * Q0508: {@code net/minecraft/recipebook/PlaceRecipe#placeRecipe}.
 *
 * <p>Covers {@code PlaceRecipe.java.patch#1.1}: checking {@link IShapedRecipe} and calling
 * {@code getRecipeWidth()}/{@code getRecipeHeight()} instead of {@code instanceof ShapedRecipe}.
 */
public final class Q0508Scenario implements QuestionScenario {
    private static final ResourceLocation RECIPE_ID = new ResourceLocation(TestMod.MOD_ID, "q0508_shaped");

    @Override
    public String questionId() {
        return "Q0508";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        JsonArray placements = new JsonArray();
        PlaceRecipe<String> placer = new PlaceRecipe<>() {
            @Override
            public void addItemToSlot(Iterator<String> it, int slot, int maxAmount, int y, int x) {
                if (it.hasNext()) {
                    JsonObject entry = new JsonObject();
                    entry.addProperty("item", it.next());
                    entry.addProperty("slot", slot);
                    entry.addProperty("y", y);
                    entry.addProperty("x", x);
                    entry.addProperty("maxAmount", maxAmount);
                    placements.add(entry);
                }
            }
        };

        // Custom IShapedRecipe that does NOT extend vanilla ShapedRecipe (2x2 inside 3x3 grid).
        IShapedRecipe<Container> customShaped = new IShapedRecipe<>() {
            @Override
            public int getRecipeWidth() {
                return 2;
            }

            @Override
            public int getRecipeHeight() {
                return 2;
            }

            @Override
            public boolean matches(Container container, Level lvl) {
                return false;
            }

            @Override
            public ItemStack assemble(Container container, RegistryAccess access) {
                return ItemStack.EMPTY;
            }

            @Override
            public boolean canCraftInDimensions(int w, int h) {
                return true;
            }

            @Override
            public ItemStack getResultItem(RegistryAccess access) {
                return new ItemStack(Items.STICK);
            }

            @Override
            public ResourceLocation getId() {
                return RECIPE_ID;
            }

            @Override
            public RecipeSerializer<?> getSerializer() {
                return RecipeSerializer.SHAPED_RECIPE;
            }

            @Override
            public RecipeType<?> getType() {
                return RecipeType.CRAFTING;
            }

            @Override
            public NonNullList<Ingredient> getIngredients() {
                return NonNullList.of(Ingredient.EMPTY,
                        Ingredient.of(Items.OAK_PLANKS),
                        Ingredient.of(Items.STONE),
                        Ingredient.of(Items.DIRT),
                        Ingredient.of(Items.SAND));
            }
        };

        List<String> items = List.of("a", "b", "c", "d");
        placer.placeRecipe(3, 3, -1, customShaped, items.iterator(), 1);

        JsonObject out = new JsonObject();
        out.add("placements", placements);
        ctx.recordReturn("PlaceRecipe.placeRecipe", out);

        // Also cover non-IShapedRecipe branch (branch#0 IFEQ taken).
        JsonArray unshapedPlacements = new JsonArray();
        PlaceRecipe<String> unshapedPlacer = new PlaceRecipe<>() {
            @Override
            public void addItemToSlot(Iterator<String> it, int slot, int maxAmount, int y, int x) {
                if (it.hasNext()) {
                    JsonObject entry = new JsonObject();
                    entry.addProperty("item", it.next());
                    entry.addProperty("slot", slot);
                    entry.addProperty("y", y);
                    entry.addProperty("x", x);
                    unshapedPlacements.add(entry);
                }
            }
        };
        net.minecraft.world.item.crafting.Recipe<Container> plainRecipe = new net.minecraft.world.item.crafting.Recipe<>() {
            @Override
            public boolean matches(Container container, Level lvl) {
                return false;
            }

            @Override
            public ItemStack assemble(Container container, RegistryAccess access) {
                return ItemStack.EMPTY;
            }

            @Override
            public boolean canCraftInDimensions(int w, int h) {
                return true;
            }

            @Override
            public ItemStack getResultItem(RegistryAccess access) {
                return new ItemStack(Items.STICK);
            }

            @Override
            public ResourceLocation getId() {
                return RECIPE_ID;
            }

            @Override
            public RecipeSerializer<?> getSerializer() {
                return RecipeSerializer.SHAPELESS_RECIPE;
            }

            @Override
            public RecipeType<?> getType() {
                return RecipeType.CRAFTING;
            }

            @Override
            public NonNullList<Ingredient> getIngredients() {
                return NonNullList.of(Ingredient.EMPTY,
                        Ingredient.of(Items.OAK_PLANKS),
                        Ingredient.of(Items.STONE));
            }
        };
        unshapedPlacer.placeRecipe(3, 3, -1, plainRecipe, List.of("x", "y").iterator(), 1);
        JsonObject plainOut = new JsonObject();
        plainOut.add("placements", unshapedPlacements);
        ctx.recordReturn("PlaceRecipe.placeRecipe.plain", plainOut);
    }
}
