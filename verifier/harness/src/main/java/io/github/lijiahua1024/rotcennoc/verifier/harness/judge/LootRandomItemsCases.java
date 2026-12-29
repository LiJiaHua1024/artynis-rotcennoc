package io.github.lijiahua1024.rotcennoc.verifier.harness.judge;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.storage.loot.LootTable;

/** LootTable#getRandomItemsRaw over random pool / rolls / entry tables. */
final class LootRandomItemsCases implements RandomCases.CaseExecutor {
    private final ServerLevel level;
    private final CaseRecorder rec;

    LootRandomItemsCases(ServerLevel level, CaseRecorder rec) {
        this.level = level;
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
            out.add("drops", LootCaseSupport.roll(level, table, c.get("rollSeed").getAsLong()));
        }));
        rec.result("LootTable.getRandomItemsRaw", out);
    }
}
