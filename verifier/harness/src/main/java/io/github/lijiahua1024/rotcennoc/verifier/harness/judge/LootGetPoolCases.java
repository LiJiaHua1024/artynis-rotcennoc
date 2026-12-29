package io.github.lijiahua1024.rotcennoc.verifier.harness.judge;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.minecraft.world.level.storage.loot.LootPool;
import net.minecraft.world.level.storage.loot.LootTable;

/** LootTable#getPool lookups over random named / unnamed pools. */
final class LootGetPoolCases implements RandomCases.CaseExecutor {
    private final CaseRecorder rec;

    LootGetPoolCases(CaseRecorder rec) {
        this.rec = rec;
    }

    @Override
    public void run(JsonObject c) {
        JsonObject out = new JsonObject();
        out.addProperty("outcome", CaseRecorder.outcome(() -> {
            LootTable.Builder builder = LootTable.lootTable();
            for (JsonElement e : c.getAsJsonArray("pools")) {
                builder.withPool(LootCaseSupport.poolBuilder(e.getAsJsonObject()));
            }
            LootTable table = builder.build();
            if (!c.get("removeName").isJsonNull()) {
                String name = c.get("removeName").getAsString();
                out.addProperty("removed", CaseRecorder.outcome(
                        () -> out.addProperty("removedPool", LootCaseSupport.name(table.removePool(name)))));
            }
            if (!c.get("addPool").isJsonNull()) {
                LootPool extra = LootCaseSupport.poolBuilder(c.getAsJsonObject("addPool")).build();
                out.addProperty("added", CaseRecorder.outcome(() -> table.addPool(extra)));
            }
            JsonObject results = new JsonObject();
            for (JsonElement q : c.getAsJsonArray("queries")) {
                String name = q.getAsString();
                results.addProperty(name, CaseRecorder.outcome(
                        () -> results.addProperty(name, LootCaseSupport.name(table.getPool(name)))));
            }
            out.add("queries", results);
        }));
        rec.result("LootTable.getPool", out);
    }
}
