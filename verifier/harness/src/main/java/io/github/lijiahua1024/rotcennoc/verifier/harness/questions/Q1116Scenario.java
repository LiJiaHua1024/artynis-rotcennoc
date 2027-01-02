package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonSyntaxException;
import io.github.lijiahua1024.rotcennoc.verifier.harness.NbtJson;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.ShapedRecipe;

/**
 * Q1116: {@code net/minecraft/world/item/crafting/ShapedRecipe#m_151274_} (itemStackFromJson).
 *
 * <p>Covers {@code patches/net/minecraft/world/item/crafting/ShapedRecipe.java.patch#5.1}:
 * delegating to {@code CraftingHelper.getItemStack(json, true, true)}.
 */
public final class Q1116Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q1116";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        runCase(ctx, "with_nbt", "{\"item\":\"minecraft:diamond_sword\",\"count\":2,\"nbt\":{\"q1116\":42}}");
        runCase(ctx, "plain_default_count", "{\"item\":\"minecraft:apple\"}");
        runCase(ctx, "zero_count_error", "{\"item\":\"minecraft:apple\",\"count\":0}");
    }

    private static void runCase(ScenarioContext ctx, String caseName, String jsonStr) {
        JsonObject input = JsonParser.parseString(jsonStr).getAsJsonObject();
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        try {
            ItemStack stack = ShapedRecipe.itemStackFromJson(input);
            out.addProperty("thrown", false);
            out.add("stack", NbtJson.itemStack(stack));
        } catch (JsonSyntaxException ex) {
            out.addProperty("thrown", true);
        }
        ctx.recordReturn("ShapedRecipe.itemStackFromJson", out);
    }
}
