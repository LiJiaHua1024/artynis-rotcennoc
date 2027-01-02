package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import it.unimi.dsi.fastutil.ints.IntList;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.player.StackedContents;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.Ingredient;

import java.util.Collection;
import java.util.List;
import java.util.stream.Stream;

/**
 * Q1105: {@code net/minecraft/world/item/crafting/Ingredient#m_43931_} (getStackingIds).
 *
 * <p>Covers {@code patches/net/minecraft/world/item/crafting/Ingredient.java.patch#2.1}:
 * {@code if (this.stackingIds == null || checkInvalidation()) { this.markValid(); ... }}
 * exercising all branch edges: initial null computation, cached hit ({@code checkInvalidation() == false}),
 * invalidated recomputation ({@code checkInvalidation() == true}), and post-markValid cached hit.
 */
public final class Q1105Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q1105";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        final ItemStack[] current = new ItemStack[]{new ItemStack(Items.APPLE)};
        Ingredient.Value dynamicValue = new Ingredient.Value() {
            @Override
            public Collection<ItemStack> getItems() {
                return List.of(current[0].copy());
            }

            @Override
            public JsonObject serialize() {
                JsonObject obj = new JsonObject();
                obj.addProperty("item", BuiltInRegistries.ITEM.getKey(current[0].getItem()).toString());
                return obj;
            }
        };

        Ingredient ingredient = Ingredient.fromValues(Stream.of(dynamicValue));

        // Step 1: stackingIds == null (true branch) -> computes APPLE and marks valid.
        IntList step1 = ingredient.getStackingIds();
        recordIds(ctx, "initial_compute", step1);

        // Step 2: stackingIds != null && checkInvalidation() == false -> stays cached as APPLE.
        current[0] = new ItemStack(Items.GOLD_INGOT);
        IntList step2 = ingredient.getStackingIds();
        recordIds(ctx, "cached_before_invalidation", step2);

        // Step 3: invalidateAll() -> stackingIds != null && checkInvalidation() == true -> recomputes GOLD_INGOT.
        Ingredient.invalidateAll();
        IntList step3 = ingredient.getStackingIds();
        recordIds(ctx, "recomputed_after_invalidation", step3);

        // Step 4: verify markValid() took effect -> stays cached as GOLD_INGOT when backing value changes.
        current[0] = new ItemStack(Items.DIAMOND);
        IntList step4 = ingredient.getStackingIds();
        recordIds(ctx, "cached_after_mark_valid", step4);
    }

    private static void recordIds(ScenarioContext ctx, String caseName, IntList ids) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("size", ids.size());
        JsonArray items = new JsonArray();
        for (int i = 0; i < ids.size(); i++) {
            ItemStack decoded = StackedContents.fromStackingIndex(ids.getInt(i));
            items.add(BuiltInRegistries.ITEM.getKey(decoded.getItem()).toString());
        }
        out.add("items", items);
        ctx.recordReturn("Ingredient.getStackingIds", out);
    }
}
