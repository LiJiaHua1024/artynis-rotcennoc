package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.SmithingTransformRecipe;

/**
 * Q1124: {@code net/minecraft/world/item/crafting/SmithingTransformRecipe#m_142505_} (isIncomplete).
 *
 * <p>Covers {@code patches/net/minecraft/world/item/crafting/SmithingTransformRecipe.java.patch#1.1}:
 * replacing {@code Ingredient::isEmpty} with {@code ForgeHooks::hasNoElements}.
 */
public final class Q1124Scenario implements QuestionScenario {
    private static final TagKey<Item> EMPTY_TAG =
            TagKey.create(Registries.ITEM, new ResourceLocation(TestMod.MOD_ID, "q1124_empty_item_tag"));

    @Override
    public String questionId() {
        return "Q1124";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Ingredient validTemplate = Ingredient.of(Items.NETHERITE_UPGRADE_SMITHING_TEMPLATE);
        Ingredient validBase = Ingredient.of(Items.DIAMOND_CHESTPLATE);
        Ingredient validAddition = Ingredient.of(Items.NETHERITE_INGOT);
        Ingredient emptyTagIngredient = Ingredient.of(EMPTY_TAG);

        recordCase(ctx, "all_valid", validTemplate, validBase, validAddition);
        recordCase(ctx, "empty_ingredient_template", Ingredient.EMPTY, validBase, validAddition);
        recordCase(ctx, "empty_tag_template", emptyTagIngredient, validBase, validAddition);
        recordCase(ctx, "empty_tag_base", validTemplate, emptyTagIngredient, validAddition);
        recordCase(ctx, "empty_tag_addition", validTemplate, validBase, emptyTagIngredient);
    }

    private static void recordCase(ScenarioContext ctx, String caseName,
                                   Ingredient template, Ingredient base, Ingredient addition) {
        SmithingTransformRecipe recipe = new SmithingTransformRecipe(
                new ResourceLocation(TestMod.MOD_ID, "q1124_" + caseName),
                template,
                base,
                addition,
                new ItemStack(Items.NETHERITE_CHESTPLATE)
        );
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("incomplete", recipe.isIncomplete());
        out.addProperty("templateIsEmpty", template.isEmpty());
        out.addProperty("baseIsEmpty", base.isEmpty());
        out.addProperty("additionIsEmpty", addition.isEmpty());
        ctx.recordReturn("SmithingTransformRecipe.isIncomplete", out);
    }
}
