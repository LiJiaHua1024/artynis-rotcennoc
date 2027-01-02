package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonSyntaxException;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.crafting.ShapedRecipe;

/**
 * Q1117: {@code net/minecraft/world/item/crafting/ShapedRecipe#m_44196_} (patternFromJson).
 *
 * <p>Covers both Forge edits in {@code patches/net/minecraft/world/item/crafting/ShapedRecipe.java.patch}:
 * {@code #4.1} ({@code MAX_HEIGHT}) and {@code #4.2} ({@code MAX_WIDTH}).
 */
public final class Q1117Scenario implements QuestionScenario {
    private static final ResourceLocation RECIPE_TALL = new ResourceLocation(TestMod.MOD_ID, "q1117_tall");
    private static final ResourceLocation RECIPE_TOO_TALL = new ResourceLocation(TestMod.MOD_ID, "q1117_too_tall");
    private static final ResourceLocation RECIPE_WIDE = new ResourceLocation(TestMod.MOD_ID, "q1117_wide");
    private static final ResourceLocation RECIPE_TOO_WIDE = new ResourceLocation(TestMod.MOD_ID, "q1117_too_wide");
    private static final ResourceLocation RECIPE_NORMAL = new ResourceLocation(TestMod.MOD_ID, "q1117_normal");

    @Override
    public String questionId() {
        return "Q1117";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ShapedRecipe.setCraftingSize(4, 4);
        ShapedRecipe.Serializer serializer = new ShapedRecipe.Serializer();

        recordCase(ctx, serializer, "tall_4x1", RECIPE_TALL, new String[]{"a", "a", "a", "a"});
        recordCase(ctx, serializer, "too_tall_5x1", RECIPE_TOO_TALL, new String[]{"a", "a", "a", "a", "a"});
        recordCase(ctx, serializer, "wide_1x4", RECIPE_WIDE, new String[]{"aaaa"});
        recordCase(ctx, serializer, "too_wide_1x5", RECIPE_TOO_WIDE, new String[]{"aaaaa"});
        recordCase(ctx, serializer, "normal_2x2", RECIPE_NORMAL, new String[]{"aa", "aa"});
    }

    private static void recordCase(ScenarioContext ctx, ShapedRecipe.Serializer serializer,
                                   String caseName, ResourceLocation id, String[] rows) {
        JsonObject recipeJson = new JsonObject();
        JsonArray pattern = new JsonArray();
        for (String row : rows) {
            pattern.add(row);
        }
        recipeJson.add("pattern", pattern);
        JsonObject key = new JsonObject();
        JsonObject stick = new JsonObject();
        stick.addProperty("item", "minecraft:stick");
        key.add("a", stick);
        recipeJson.add("key", key);
        JsonObject result = new JsonObject();
        result.addProperty("item", "minecraft:diamond");
        recipeJson.add("result", result);

        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        try {
            ShapedRecipe recipe = serializer.fromJson(id, recipeJson);
            out.addProperty("ok", true);
            out.addProperty("width", recipe.getWidth());
            out.addProperty("height", recipe.getHeight());
        } catch (JsonSyntaxException e) {
            out.addProperty("ok", false);
            out.addProperty("error", e.getMessage());
        }
        ctx.recordReturn("ShapedRecipe.patternFromJson", out);
    }
}
