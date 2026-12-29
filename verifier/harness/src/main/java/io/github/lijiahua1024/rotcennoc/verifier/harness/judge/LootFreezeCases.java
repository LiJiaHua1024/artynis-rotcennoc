package io.github.lijiahua1024.rotcennoc.verifier.harness.judge;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.storage.loot.LootPool;
import net.minecraft.world.level.storage.loot.LootTable;

import java.util.ArrayList;
import java.util.List;

/** LootTable#freeze: table flag, cascading pool freeze, and post-freeze add/remove rejection. */
final class LootFreezeCases implements RandomCases.CaseExecutor {
    private final ServerLevel level;
    private final CaseRecorder rec;

    LootFreezeCases(ServerLevel level, CaseRecorder rec) {
        this.level = level;
        this.rec = rec;
    }

    @Override
    public void run(JsonObject c) {
        JsonObject out = new JsonObject();
        LootTable table = LootTable.lootTable().build();
        List<LootPool> created = new ArrayList<>();
        out.addProperty("outcome", CaseRecorder.outcome(() -> {
            for (JsonElement e : c.getAsJsonArray("pools")) {
                LootPool pool = LootCaseSupport.poolBuilder(e.getAsJsonObject()).build();
                table.addPool(pool);
                created.add(pool);
            }
            out.addProperty("frozenBefore", table.isFrozen());
            out.addProperty("freezeOutcome", CaseRecorder.outcome(table::freeze));
            out.addProperty("frozenAfter", table.isFrozen());
            JsonArray pools = new JsonArray();
            for (LootPool pool : created) {
                pools.add(String.valueOf(pool.getName()) + "|frozen=" + pool.isFrozen());
            }
            out.add("pools", pools);
            if (c.get("twice").getAsBoolean()) {
                out.addProperty("freezeTwiceOutcome", CaseRecorder.outcome(table::freeze));
                out.addProperty("frozenAfterTwice", table.isFrozen());
            }
            String post = c.get("post").getAsString();
            if ("add".equals(post)) {
                LootPool extra = LootPool.lootPool().name(c.get("postName").getAsString())
                        .setRolls(net.minecraft.world.level.storage.loot.providers.number.ConstantValue.exactly(1.0F))
                        .add(net.minecraft.world.level.storage.loot.entries.LootItem
                                .lootTableItem(CaseRecorder.item(c.get("postItem")))
                                .apply(net.minecraft.world.level.storage.loot.functions.SetItemCountFunction.setCount(
                                        net.minecraft.world.level.storage.loot.providers.number.ConstantValue.exactly(
                                                c.get("postCount").getAsInt()))))
                        .build();
                out.addProperty("postOutcome", CaseRecorder.outcome(() -> table.addPool(extra)));
                out.addProperty("postFound", LootCaseSupport.name(table.getPool(c.get("postName").getAsString())));
            } else if ("remove".equals(post)) {
                String name = c.get("postName").getAsString();
                out.addProperty("postOutcome", CaseRecorder.outcome(
                        () -> out.addProperty("postRemoved", LootCaseSupport.name(table.removePool(name)))));
            }
            out.addProperty("frozenEnd", table.isFrozen());
            out.add("drops", LootCaseSupport.roll(level, table, c.get("rollSeed").getAsLong()));
        }));
        rec.result("LootTable.freeze", out);
    }
}
