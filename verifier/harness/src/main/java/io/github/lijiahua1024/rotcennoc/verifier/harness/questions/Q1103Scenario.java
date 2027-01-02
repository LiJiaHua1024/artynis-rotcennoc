package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.Ingredient;

/**
 * Q1103: {@code net/minecraft/world/item/crafting/Ingredient#m_288218_} (fromJson(JsonElement, boolean)).
 *
 * <p>Covers {@code Ingredient.java.patch#6.1}: delegating to
 * {@code CraftingHelper.getIngredient(json, allowEmpty)} before falling back to vanilla JSON parsing.
 */
public final class Q1103Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q1103";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ItemStack dmg5Sword = new ItemStack(Items.IRON_SWORD);
        dmg5Sword.setDamageValue(5);
        ItemStack dmg0Sword = new ItemStack(Items.IRON_SWORD);
        dmg0Sword.setDamageValue(0);
        ItemStack apple = new ItemStack(Items.APPLE);

        // Key discriminator: Forge NBT ingredient with "item" field.
        // Forge parses it as non-vanilla NBTIngredient (matches dmg5 only);
        // reverted vanilla ignores "type" and matches both dmg5 and dmg0 as vanilla Ingredient.
        JsonElement forgeNbt = JsonParser.parseString(
                "{\"type\":\"forge:nbt\",\"item\":\"minecraft:iron_sword\",\"count\":1,\"nbt\":\"{Damage:5}\"}");
        probe(ctx, "forge_nbt_ingredient", forgeNbt, false, dmg5Sword, dmg0Sword, apple);

        // Vanilla item object.
        JsonElement vanillaItem = JsonParser.parseString("{\"item\":\"minecraft:apple\"}");
        probe(ctx, "vanilla_item", vanillaItem, false, dmg5Sword, dmg0Sword, apple);

        // Vanilla array ingredient.
        JsonElement vanillaArr = JsonParser.parseString("[{\"item\":\"minecraft:apple\"},{\"item\":\"minecraft:iron_sword\"}]");
        probe(ctx, "vanilla_array", vanillaArr, true, dmg5Sword, dmg0Sword, apple);

        // Null element.
        probe(ctx, "json_null", JsonNull.INSTANCE, false, dmg5Sword, dmg0Sword, apple);

        // Java null (covers branch#2 IFNULL taken).
        probe(ctx, "java_null", null, false, dmg5Sword, dmg0Sword, apple);
    }

    private static void probe(ScenarioContext ctx, String caseName, JsonElement json, boolean allowEmpty,
                              ItemStack dmg5Sword, ItemStack dmg0Sword, ItemStack apple) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        try {
            Ingredient ing = Ingredient.fromJson(json, allowEmpty);
            out.addProperty("outcome", "ok");
            out.addProperty("isVanilla", ing.isVanilla());
            out.addProperty("matchesDmg5Sword", ing.test(dmg5Sword));
            out.addProperty("matchesDmg0Sword", ing.test(dmg0Sword));
            out.addProperty("matchesApple", ing.test(apple));
        } catch (Exception e) {
            out.addProperty("outcome", "exception:" + e.getClass().getSimpleName());
        }
        ctx.recordReturn("Ingredient.fromJson", out);
    }
}
