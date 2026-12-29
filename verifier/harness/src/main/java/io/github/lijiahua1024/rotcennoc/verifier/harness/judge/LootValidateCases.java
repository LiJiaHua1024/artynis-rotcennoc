package io.github.lijiahua1024.rotcennoc.verifier.harness.judge;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.loot.LootPool;
import net.minecraft.world.level.storage.loot.LootTable;
import net.minecraft.world.level.storage.loot.ValidationContext;
import net.minecraft.world.level.storage.loot.entries.LootItem;
import net.minecraft.world.level.storage.loot.entries.LootTableReference;
import net.minecraft.world.level.storage.loot.functions.SetItemCountFunction;
import net.minecraft.world.level.storage.loot.parameters.LootContextParamSets;
import net.minecraft.world.level.storage.loot.providers.number.ConstantValue;

import java.util.ArrayList;
import java.util.List;

/** LootTable#validate over random valid / broken loot table references. */
final class LootValidateCases implements RandomCases.CaseExecutor {
    private final MinecraftServer server;
    private final CaseRecorder rec;

    LootValidateCases(MinecraftServer server, CaseRecorder rec) {
        this.server = server;
        this.rec = rec;
    }

    @Override
    public void run(JsonObject c) {
        JsonObject out = new JsonObject();
        out.addProperty("outcome", CaseRecorder.outcome(() -> {
            LootTable.Builder builder = LootTable.lootTable();
            for (JsonElement pe : c.getAsJsonArray("pools")) {
                JsonObject poolSpec = pe.getAsJsonObject();
                LootPool.Builder pool = LootPool.lootPool()
                        .setRolls(ConstantValue.exactly(poolSpec.get("rolls").getAsInt()));
                for (JsonElement ee : poolSpec.getAsJsonArray("entries")) {
                    JsonObject entry = ee.getAsJsonObject();
                    if ("ref".equals(entry.get("kind").getAsString())) {
                        pool.add(LootTableReference.lootTableReference(new ResourceLocation(entry.get("id").getAsString())));
                    } else {
                        pool.add(LootItem.lootTableItem(CaseRecorder.item(entry.get("item")))
                                .apply(SetItemCountFunction.setCount(ConstantValue.exactly(entry.get("count").getAsInt()))));
                    }
                }
                builder.withPool(pool);
            }
            LootTable table = builder.build();
            ValidationContext ctx = new ValidationContext(LootContextParamSets.EMPTY, server.getLootData());
            table.validate(ctx);
            List<String> problems = new ArrayList<>();
            ctx.getProblems().forEach((k, v) -> problems.add(k + "=" + v));
            problems.sort(String::compareTo);
            JsonArray arr = new JsonArray();
            problems.forEach(arr::add);
            out.add("problems", arr);
        }));
        rec.result("LootTable.validate", out);
    }
}
