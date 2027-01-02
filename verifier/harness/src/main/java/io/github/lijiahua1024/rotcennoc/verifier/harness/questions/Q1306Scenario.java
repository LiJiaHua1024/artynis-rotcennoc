package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BrewingStandBlockEntity;

/**
 * Q1306: {@code net/minecraft/world/level/block/entity/BrewingStandBlockEntity#m_155294_} (isBrewable).
 *
 * <p>Covers {@code patches/net/minecraft/world/level/block/entity/BrewingStandBlockEntity.java.patch#1.1}:
 * delegates non-empty ingredient checks to {@code BrewingRecipeRegistry.canBrew}.
 */
public final class Q1306Scenario implements QuestionScenario {
    private static final BlockPos STAND_POS = QuestionArena.ORIGIN;

    @Override
    public String questionId() {
        return "Q1306";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        level.setBlock(STAND_POS, Blocks.AIR.defaultBlockState(), 3);
        try {
            // Case 1: custom Forge brewing recipe (registered in TestMod) -> Forge starts brewing, vanilla does not.
            runCase(ctx, level, "forge_custom_recipe",
                    new ItemStack(Items.GLASS_BOTTLE),
                    new ItemStack(TestMod.TEST_FUEL_REMAINDER_ITEM.get()));

            // Case 2: empty ingredient slot -> does not brew.
            runCase(ctx, level, "empty_ingredient",
                    new ItemStack(Items.GLASS_BOTTLE),
                    ItemStack.EMPTY);

            // Case 3: non-brewable ingredient -> does not brew.
            runCase(ctx, level, "invalid_ingredient",
                    new ItemStack(Items.GLASS_BOTTLE),
                    new ItemStack(Items.STONE));
        } finally {
            level.setBlock(STAND_POS, Blocks.AIR.defaultBlockState(), 3);
        }
    }

    private static void runCase(ScenarioContext ctx, ServerLevel level, String caseName,
                                ItemStack bottle, ItemStack ingredient) {
        level.setBlock(STAND_POS, Blocks.AIR.defaultBlockState(), 3);
        level.setBlock(STAND_POS, Blocks.BREWING_STAND.defaultBlockState(), 3);
        BrewingStandBlockEntity be = (BrewingStandBlockEntity) level.getBlockEntity(STAND_POS);
        if (be == null) {
            throw new IllegalStateException("Expected BrewingStandBlockEntity at " + STAND_POS);
        }
        be.setItem(0, bottle);
        be.setItem(3, ingredient);
        be.setItem(4, new ItemStack(Items.BLAZE_POWDER));
        BrewingStandBlockEntity.serverTick(level, STAND_POS, level.getBlockState(STAND_POS), be);

        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("fuelCountAfter", be.getItem(4).getCount());
        out.addProperty("ingredientCountAfter", be.getItem(3).getCount());
        ctx.recordReturn("BrewingStandBlockEntity.isBrewable", out);
    }
}
