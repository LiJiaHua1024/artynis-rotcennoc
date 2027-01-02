package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BrewingStandBlockEntity;
import net.minecraftforge.common.brewing.BrewingRecipeRegistry;

/**
 * Q1307: {@code net/minecraft/world/level/block/entity/BrewingStandBlockEntity#m_7013_} (canPlaceItem).
 *
 * <p>Covers both Forge edits in {@code patches/net/minecraft/world/level/block/entity/BrewingStandBlockEntity.java.patch}:
 * {@code #3.1} ({@code isValidIngredient}) and {@code #3.2} ({@code isValidInput}).
 */
public final class Q1307Scenario implements QuestionScenario {
    private static final BlockPos POS = QuestionArena.ORIGIN;

    @Override
    public String questionId() {
        return "Q1307";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ItemStack customInput = new ItemStack(Items.STICK);
        ItemStack customIngredient = new ItemStack(Items.FEATHER);
        if (!BrewingRecipeRegistry.isValidIngredient(customIngredient)) {
            BrewingRecipeRegistry.addRecipe(
                    Ingredient.of(Items.STICK),
                    Ingredient.of(Items.FEATHER),
                    new ItemStack(Items.ARROW));
        }

        level.setBlock(POS, Blocks.BREWING_STAND.defaultBlockState(), Block.UPDATE_CLIENTS);
        try {
            BrewingStandBlockEntity be = (BrewingStandBlockEntity) level.getBlockEntity(POS);
            JsonObject out = new JsonObject();
            out.addProperty("slot3CustomIngredient", be.canPlaceItem(3, customIngredient));
            out.addProperty("slot3Invalid", be.canPlaceItem(3, new ItemStack(Items.DIRT)));
            out.addProperty("slot0CustomInput", be.canPlaceItem(0, customInput));
            out.addProperty("slot0Invalid", be.canPlaceItem(0, new ItemStack(Items.DIRT)));
            out.addProperty("slot4BlazePowder", be.canPlaceItem(4, new ItemStack(Items.BLAZE_POWDER)));
            out.addProperty("slot4Invalid", be.canPlaceItem(4, new ItemStack(Items.DIRT)));
            ctx.recordReturn("BrewingStandBlockEntity.canPlaceItem", out);
        } finally {
            level.setBlock(POS, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
        }
    }
}
