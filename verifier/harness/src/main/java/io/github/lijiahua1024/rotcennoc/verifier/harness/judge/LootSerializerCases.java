package io.github.lijiahua1024.rotcennoc.verifier.harness.judge;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.minecraft.world.level.storage.loot.Deserializers;
import net.minecraft.world.level.storage.loot.LootTable;

/** LootTable$Serializer#serialize over random built tables. */
final class LootSerializerCases implements RandomCases.CaseExecutor {
    private final CaseRecorder rec;

    LootSerializerCases(CaseRecorder rec) {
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
            Gson gson = Deserializers.createLootTableSerializer().create();
            out.addProperty("json", gson.toJson(table));
            JsonElement tree = gson.toJsonTree(table);
            out.addProperty("hasPools", tree.isJsonObject() && tree.getAsJsonObject().has("pools"));
            out.addProperty("poolCount", tree.isJsonObject() && tree.getAsJsonObject().has("pools")
                    ? tree.getAsJsonObject().getAsJsonArray("pools").size() : -1);
        }));
        rec.result("LootTable.Serializer.serialize", out);
    }
}
