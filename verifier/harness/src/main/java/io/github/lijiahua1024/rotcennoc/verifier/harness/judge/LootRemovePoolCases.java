package io.github.lijiahua1024.rotcennoc.verifier.harness.judge;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.storage.loot.LootPool;
import net.minecraft.world.level.storage.loot.LootTable;

/** LootTable#removePool mixed with freeze / add / get / roll in random order. */
final class LootRemovePoolCases implements RandomCases.CaseExecutor {
    private final ServerLevel level;
    private final CaseRecorder rec;

    LootRemovePoolCases(ServerLevel level, CaseRecorder rec) {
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
            int step = 0;
            for (JsonElement e : c.getAsJsonArray("ops")) {
                JsonObject op = e.getAsJsonObject();
                String kind = op.get("op").getAsString();
                JsonObject data = new JsonObject();
                data.addProperty("step", step++);
                data.addProperty("op", kind);
                switch (kind) {
                    case "remove" -> {
                        String name = op.get("name").getAsString();
                        data.addProperty("outcome", CaseRecorder.outcome(
                                () -> data.addProperty("pool", LootCaseSupport.name(table.removePool(name)))));
                    }
                    case "get" -> {
                        String name = op.get("name").getAsString();
                        data.addProperty("outcome", CaseRecorder.outcome(
                                () -> data.addProperty("pool", LootCaseSupport.name(table.getPool(name)))));
                    }
                    case "freeze" -> data.addProperty("outcome", CaseRecorder.outcome(table::freeze));
                    case "add" -> {
                        LootPool pool = LootCaseSupport.poolBuilder(op).build();
                        data.addProperty("outcome", CaseRecorder.outcome(() -> table.addPool(pool)));
                    }
                    case "roll" -> data.addProperty("outcome", CaseRecorder.outcome(
                            () -> data.add("drops", LootCaseSupport.roll(level, table, c.get("rollSeed").getAsLong()))));
                    default -> throw new IllegalArgumentException("Unknown op " + kind);
                }
                rec.result("LootTable.removePoolOp", data);
            }
            out.add("drops", LootCaseSupport.roll(level, table, c.get("rollSeed").getAsLong()));
        }));
        rec.result("LootTable.removePool", out);
    }
}
