package io.github.lijiahua1024.rotcennoc.verifier.harness.judge;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.mojang.datafixers.DSL;
import com.mojang.datafixers.DataFixer;
import com.mojang.datafixers.DataFixerBuilder;
import com.mojang.datafixers.schemas.Schema;
import com.mojang.datafixers.types.templates.TypeTemplate;
import com.mojang.serialization.Dynamic;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.util.datafix.fixes.References;
import net.minecraft.util.datafix.fixes.StructuresBecomeConfiguredFix;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * StructuresBecomeConfiguredFix#findUpdatedStructureType (m_207723_): registered conversions and
 * non-minecraft namespaced pass-through only (D31 keeps Fabric for unnamespaced unknown ids).
 */
final class StructuresFixCases implements RandomCases.CaseExecutor {
    private final CaseRecorder rec;
    private final DataFixer fixer;

    StructuresFixCases(CaseRecorder rec) {
        this.rec = rec;
        DataFixerBuilder builder = new DataFixerBuilder(2);
        builder.addSchema(1, (version, parent) -> new Schema(version, parent) {
            @Override
            public void registerTypes(Schema schema, Map<String, Supplier<TypeTemplate>> entityTypes,
                                      Map<String, Supplier<TypeTemplate>> blockEntityTypes) {
                schema.registerType(true, References.CHUNK, DSL::remainder);
            }

            @Override
            public Map<String, Supplier<TypeTemplate>> registerEntities(Schema schema) {
                return Map.of();
            }

            @Override
            public Map<String, Supplier<TypeTemplate>> registerBlockEntities(Schema schema) {
                return Map.of();
            }
        });
        Schema schema2 = builder.addSchema(2, Schema::new);
        builder.addFixer(new StructuresBecomeConfiguredFix(schema2));
        this.fixer = builder.buildUnoptimized();
    }

    @Override
    public void run(JsonObject c) {
        String id = c.get("id").getAsString();
        CompoundTag starts = new CompoundTag();
        CompoundTag entry = new CompoundTag();
        entry.putString("id", id);
        starts.put(id, entry);
        for (JsonElement element : c.getAsJsonArray("extras")) {
            String extra = element.getAsString();
            CompoundTag extraTag = new CompoundTag();
            extraTag.putString("id", extra);
            starts.put(extra, extraTag);
        }
        CompoundTag structures = new CompoundTag();
        structures.put("starts", starts);
        structures.put("References", new CompoundTag());
        CompoundTag chunk = new CompoundTag();
        chunk.put("structures", structures);

        JsonObject out = new JsonObject();
        out.addProperty("input", id);
        out.addProperty("outcome", CaseRecorder.outcome(() -> {
            Dynamic<Tag> result = fixer.update(References.CHUNK, new Dynamic<>(NbtOps.INSTANCE, chunk), 1, 2);
            CompoundTag outChunk = (CompoundTag) result.getValue();
            CompoundTag outStarts = outChunk.getCompound("structures").getCompound("starts");
            List<String> keys = new ArrayList<>(outStarts.getAllKeys());
            Collections.sort(keys);
            JsonArray arr = new JsonArray();
            for (String key : keys) {
                arr.add(key + "|" + outStarts.getCompound(key).getString("id"));
            }
            out.add("result", arr);
        }));
        rec.result("StructuresBecomeConfiguredFix.findUpdatedStructureType", out);
    }
}
