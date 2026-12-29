package io.github.lijiahua1024.rotcennoc.verifier.harness.judge;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.storage.loot.LootContext;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.LootPool;
import net.minecraft.world.level.storage.loot.LootTable;
import net.minecraft.world.level.storage.loot.entries.LootItem;
import net.minecraft.world.level.storage.loot.functions.SetItemCountFunction;
import net.minecraft.world.level.storage.loot.parameters.LootContextParamSets;
import net.minecraft.world.level.storage.loot.providers.number.ConstantValue;
import net.minecraft.world.level.storage.loot.providers.number.UniformGenerator;

/** Shared builders and recording helpers for the LootTable random cases. */
final class LootCaseSupport {
    private LootCaseSupport() {
    }

    static LootPool.Builder poolBuilder(JsonObject spec) {
        LootPool.Builder builder = LootPool.lootPool();
        if (spec.has("name") && !spec.get("name").isJsonNull()) {
            builder.name(spec.get("name").getAsString());
        }
        if (spec.has("rolls") && spec.get("rolls").isJsonObject()) {
            JsonObject rolls = spec.getAsJsonObject("rolls");
            if ("uniform".equals(rolls.get("type").getAsString())) {
                builder.setRolls(UniformGenerator.between(rolls.get("min").getAsInt(), rolls.get("max").getAsInt()));
            } else {
                builder.setRolls(ConstantValue.exactly(rolls.get("value").getAsInt()));
            }
        } else if (spec.has("rolls")) {
            builder.setRolls(ConstantValue.exactly(spec.get("rolls").getAsInt()));
        } else {
            builder.setRolls(ConstantValue.exactly(1.0F));
        }
        if (spec.has("entries")) {
            for (JsonElement element : spec.getAsJsonArray("entries")) {
                JsonObjectEntry(builder, element.getAsJsonObject());
            }
        } else {
            JsonObjectEntry(builder, spec);
        }
        return builder;
    }

    private static void JsonObjectEntry(LootPool.Builder builder, JsonObject entry) {
        builder.add(LootItem.lootTableItem(CaseRecorder.item(entry.get("item")))
                .apply(SetItemCountFunction.setCount(ConstantValue.exactly(entry.get("count").getAsInt()))));
    }

    static String name(LootPool pool) {
        return pool == null ? "null" : String.valueOf(pool.getName());
    }

    static JsonArray roll(ServerLevel level, LootTable table, long seed) {
        LootParams params = new LootParams.Builder(level).create(LootContextParamSets.EMPTY);
        LootContext context = new LootContext.Builder(params).withOptionalRandomSeed(seed).create(null);
        JsonArray drops = new JsonArray();
        table.getRandomItemsRaw(context, stack -> drops.add(CaseRecorder.id(stack.getItem()) + "*" + stack.getCount()));
        return drops;
    }
}
