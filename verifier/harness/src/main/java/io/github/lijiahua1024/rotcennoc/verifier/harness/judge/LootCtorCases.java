package io.github.lijiahua1024.rotcennoc.verifier.harness.judge;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.storage.loot.LootPool;
import net.minecraft.world.level.storage.loot.LootTable;

import java.util.ArrayList;
import java.util.List;

/** LootTable#<init> (mutable pools) mixed with addPool / removePool / getPool / roll. */
final class LootCtorCases implements RandomCases.CaseExecutor {
    private final ServerLevel level;
    private final CaseRecorder rec;

    LootCtorCases(ServerLevel level, CaseRecorder rec) {
        this.level = level;
        this.rec = rec;
    }

    @Override
    public void run(JsonObject c) {
        LootTable.Builder builder = LootTable.lootTable();
        for (JsonElement e : c.getAsJsonArray("built")) {
            builder.withPool(LootCaseSupport.poolBuilder(e.getAsJsonObject()));
        }
        LootTable table = builder.build();
        List<LootPool> created = new ArrayList<>();
        int step = 0;
        for (JsonElement e : c.getAsJsonArray("ops")) {
            JsonObject op = e.getAsJsonObject();
            String kind = op.get("op").getAsString();
            JsonObject data = new JsonObject();
            data.addProperty("step", step++);
            data.addProperty("op", kind);
            switch (kind) {
                case "add" -> {
                    LootPool pool = LootCaseSupport.poolBuilder(op).build();
                    created.add(pool);
                    data.addProperty("outcome", CaseRecorder.outcome(() -> table.addPool(pool)));
                }
                case "addExisting" -> {
                    if (created.isEmpty()) {
                        data.addProperty("outcome", "no pool yet");
                    } else {
                        LootPool pool = created.get(Math.floorMod(op.get("index").getAsInt(), created.size()));
                        data.addProperty("outcome", CaseRecorder.outcome(() -> table.addPool(pool)));
                    }
                }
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
                case "roll" -> data.addProperty("outcome", CaseRecorder.outcome(
                        () -> data.add("drops", LootCaseSupport.roll(level, table, c.get("rollSeed").getAsLong()))));
                default -> throw new IllegalArgumentException("Unknown op " + kind);
            }
            rec.result("LootTable.ctorOp", data);
        }
    }
}
