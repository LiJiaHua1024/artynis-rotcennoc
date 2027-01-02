package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.util.profiling.InactiveProfiler;
import net.minecraft.util.profiling.ProfilerFiller;
import net.minecraft.world.item.crafting.RecipeManager;
import net.minecraftforge.common.crafting.conditions.ICondition;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Q1112: {@code net/minecraft/world/item/crafting/RecipeManager#apply}.
 *
 * <p>Covers:
 * <ul>
 *   <li>#2.1: skipping recipe entries whose path starts with {@code "_"}</li>
 *   <li>#2.2: {@code isJsonObject()} check, {@code CraftingHelper.processConditions(...)},
 *       context-aware {@code fromJson(...)}, and skipping {@code null} recipe results</li>
 * </ul>
 */
public final class Q1112Scenario implements QuestionScenario {
    private static final ResourceLocation ID_UNDERSCORE = new ResourceLocation(TestMod.MOD_ID, "_q1112_meta");
    private static final ResourceLocation ID_COND_FALSE = new ResourceLocation(TestMod.MOD_ID, "q1112_cond_false");
    private static final ResourceLocation ID_COND_TRUE = new ResourceLocation(TestMod.MOD_ID, "q1112_cond_true");
    private static final ResourceLocation ID_PLAIN = new ResourceLocation(TestMod.MOD_ID, "q1112_plain");
    private static final ResourceLocation ID_NULL_RECIPE = new ResourceLocation(TestMod.MOD_ID, "q1112_null_recipe");
    private static final ResourceLocation ID_NON_OBJECT = new ResourceLocation(TestMod.MOD_ID, "q1112_non_object");
    private static final ResourceLocation ID_BAD_TYPE = new ResourceLocation(TestMod.MOD_ID, "q1112_bad_type");

    @Override
    public String questionId() {
        return "Q1112";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ResourceManager rm = server.getResourceManager();

        // Case 1: underscore prefix (#2.1) + conditions false/true + plain recipe (#2.2).
        ExposedRecipeManager mgr1 = new ExposedRecipeManager(ICondition.IContext.EMPTY);
        Map<ResourceLocation, JsonElement> batch1 = new LinkedHashMap<>();
        batch1.put(ID_UNDERSCORE, shapelessRecipe(null));
        batch1.put(ID_COND_FALSE, shapelessRecipe("forge:false"));
        batch1.put(ID_COND_TRUE, shapelessRecipe("forge:true"));
        batch1.put(ID_PLAIN, shapelessRecipe(null));
        String exc1 = applySafely(mgr1, batch1, rm);
        JsonObject out1 = new JsonObject();
        out1.addProperty("case", "filter_and_conditions");
        out1.addProperty("exception", exc1);
        out1.addProperty("hasUnderscore", mgr1.byKey(ID_UNDERSCORE).isPresent());
        out1.addProperty("hasCondFalse", mgr1.byKey(ID_COND_FALSE).isPresent());
        out1.addProperty("hasCondTrue", mgr1.byKey(ID_COND_TRUE).isPresent());
        out1.addProperty("hasPlain", mgr1.byKey(ID_PLAIN).isPresent());
        out1.addProperty("hadErrors", mgr1.hadErrorsLoading());
        out1.add("loadedIds", sortedIds(mgr1));
        ctx.recordReturn("RecipeManager.apply", out1);

        // Case 2: serializer returns null (forge:conditional with empty recipes list) -> recipe == null branch.
        ExposedRecipeManager mgr2 = new ExposedRecipeManager(ICondition.IContext.EMPTY);
        Map<ResourceLocation, JsonElement> batch2 = new LinkedHashMap<>();
        JsonObject emptyConditional = new JsonObject();
        emptyConditional.addProperty("type", "forge:conditional");
        emptyConditional.add("recipes", new JsonArray());
        batch2.put(ID_NULL_RECIPE, emptyConditional);
        String exc2 = applySafely(mgr2, batch2, rm);
        JsonObject out2 = new JsonObject();
        out2.addProperty("case", "null_recipe_serializer");
        out2.addProperty("exception", exc2);
        out2.addProperty("hasNullRecipe", mgr2.byKey(ID_NULL_RECIPE).isPresent());
        out2.addProperty("hadErrors", mgr2.hadErrorsLoading());
        out2.add("loadedIds", sortedIds(mgr2));
        ctx.recordReturn("RecipeManager.apply", out2);

        // Case 3: non-JsonObject entry (isJsonObject() == false branch) and unknown serializer type (fromJson lambda).
        ExposedRecipeManager mgr3 = new ExposedRecipeManager(ICondition.IContext.EMPTY);
        Map<ResourceLocation, JsonElement> batch3 = new LinkedHashMap<>();
        batch3.put(ID_NON_OBJECT, new JsonArray());
        JsonObject badType = new JsonObject();
        badType.addProperty("type", TestMod.MOD_ID + ":q1112_unknown_serializer");
        batch3.put(ID_BAD_TYPE, badType);
        String exc3 = applySafely(mgr3, batch3, rm);
        JsonObject out3 = new JsonObject();
        out3.addProperty("case", "non_object_and_bad_type");
        out3.addProperty("exception", exc3);
        out3.addProperty("hasNonObject", mgr3.byKey(ID_NON_OBJECT).isPresent());
        out3.addProperty("hasBadType", mgr3.byKey(ID_BAD_TYPE).isPresent());
        out3.addProperty("hadErrors", mgr3.hadErrorsLoading());
        out3.add("loadedIds", sortedIds(mgr3));
        ctx.recordReturn("RecipeManager.apply", out3);
    }

    private static String applySafely(ExposedRecipeManager mgr, Map<ResourceLocation, JsonElement> entries,
                                      ResourceManager rm) {
        try {
            mgr.runApply(entries, rm, InactiveProfiler.INSTANCE);
            return "none";
        } catch (RuntimeException e) {
            return e.getClass().getSimpleName();
        }
    }

    private static JsonObject shapelessRecipe(String conditionType) {
        JsonObject recipe = new JsonObject();
        recipe.addProperty("type", "minecraft:crafting_shapeless");
        if (conditionType != null) {
            JsonArray conds = new JsonArray();
            JsonObject cond = new JsonObject();
            cond.addProperty("type", conditionType);
            conds.add(cond);
            recipe.add("conditions", conds);
        }
        JsonArray ingredients = new JsonArray();
        JsonObject ing = new JsonObject();
        ing.addProperty("item", "minecraft:stick");
        ingredients.add(ing);
        recipe.add("ingredients", ingredients);
        JsonObject result = new JsonObject();
        result.addProperty("item", "minecraft:apple");
        result.addProperty("count", 1);
        recipe.add("result", result);
        return recipe;
    }

    private static JsonArray sortedIds(RecipeManager mgr) {
        List<ResourceLocation> ids = new ArrayList<>(mgr.getRecipeIds().toList());
        ids.sort(Comparator.comparing(ResourceLocation::toString));
        JsonArray arr = new JsonArray();
        for (ResourceLocation id : ids) {
            arr.add(id.toString());
        }
        return arr;
    }

    private static final class ExposedRecipeManager extends RecipeManager {
        ExposedRecipeManager(ICondition.IContext context) {
            super(context);
        }

        void runApply(Map<ResourceLocation, JsonElement> entries, ResourceManager rm, ProfilerFiller profiler) {
            this.apply(entries, rm, profiler);
        }
    }
}
