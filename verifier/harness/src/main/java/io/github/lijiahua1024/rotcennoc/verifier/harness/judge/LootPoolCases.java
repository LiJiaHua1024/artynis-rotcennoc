package io.github.lijiahua1024.rotcennoc.verifier.harness.judge;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.storage.loot.Deserializers;
import net.minecraft.world.level.storage.loot.LootContext;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.LootPool;
import net.minecraft.world.level.storage.loot.LootTable;
import net.minecraft.world.level.storage.loot.entries.LootItem;
import net.minecraft.world.level.storage.loot.functions.SetItemCountFunction;
import net.minecraft.world.level.storage.loot.parameters.LootContextParamSets;
import net.minecraft.world.level.storage.loot.providers.number.ConstantValue;

import java.util.ArrayList;
import java.util.List;

/** LootTable#addPool mixed with removePool / getPool / freeze in random order. */
final class LootPoolCases implements RandomCases.CaseExecutor {
    private final ServerLevel level;
    private final CaseRecorder rec;

    LootPoolCases(ServerLevel level, CaseRecorder rec) {
        this.level = level;
        this.rec = rec;
    }

    @Override
    public void run(JsonObject c) {
        LootTable table = LootTable.lootTable().build();
        List<LootPool> created = new ArrayList<>();
        long rollSeed = c.get("rollSeed").getAsLong();
        int step = 0;
        for (JsonElement element : c.getAsJsonArray("ops")) {
            JsonObject op = element.getAsJsonObject();
            String kind = op.get("op").getAsString();
            JsonObject data = new JsonObject();
            data.addProperty("step", step++);
            data.addProperty("op", kind);
            switch (kind) {
                case "add" -> {
                    LootPool pool = pool(op);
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
                            () -> data.addProperty("pool", indexOf(created, table.removePool(name)))));
                }
                case "get" -> {
                    String name = op.get("name").getAsString();
                    data.addProperty("outcome", CaseRecorder.outcome(
                            () -> data.addProperty("pool", indexOf(created, table.getPool(name)))));
                }
                case "freeze" -> data.addProperty("outcome", CaseRecorder.outcome(table::freeze));
                case "roll" -> data.addProperty("outcome",
                        CaseRecorder.outcome(() -> data.add("drops", roll(table, rollSeed))));
                default -> throw new IllegalArgumentException("Unknown op " + kind);
            }
            data.addProperty("frozen", table.isFrozen());
            rec.result("LootTable.op", data);
        }

        JsonObject end = new JsonObject();
        JsonArray pools = new JsonArray();
        for (LootPool pool : created) {
            pools.add(pool.getName() + "|frozen=" + pool.isFrozen());
        }
        end.add("created", pools);
        end.addProperty("serialize", CaseRecorder.outcome(() -> end.addProperty("json",
                Deserializers.createLootTableSerializer().create().toJson(table))));
        rec.result("LootTable.end", end);
    }

    private static LootPool pool(JsonObject op) {
        LootPool.Builder builder = LootPool.lootPool()
                .setRolls(ConstantValue.exactly(1.0F))
                .add(LootItem.lootTableItem(CaseRecorder.item(op.get("item")))
                        .apply(SetItemCountFunction.setCount(ConstantValue.exactly(op.get("count").getAsInt()))));
        if (!op.get("name").isJsonNull()) {
            builder.name(op.get("name").getAsString());
        }
        return builder.build();
    }

    private static int indexOf(List<LootPool> created, LootPool pool) {
        if (pool == null) {
            return -1;
        }
        for (int i = 0; i < created.size(); i++) {
            if (created.get(i) == pool) {
                return i;
            }
        }
        return -2;
    }

    private JsonArray roll(LootTable table, long seed) {
        LootParams params = new LootParams.Builder(level).create(LootContextParamSets.EMPTY);
        LootContext context = new LootContext.Builder(params).withOptionalRandomSeed(seed).create(null);
        JsonArray drops = new JsonArray();
        table.getRandomItemsRaw(context, stack -> drops.add(CaseRecorder.id(stack.getItem()) + "*" + stack.getCount()));
        return drops;
    }
}
