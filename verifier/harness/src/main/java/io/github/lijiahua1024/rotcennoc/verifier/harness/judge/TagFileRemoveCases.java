package io.github.lijiahua1024.rotcennoc.verifier.harness.judge;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.JsonOps;
import net.minecraft.tags.TagEntry;
import net.minecraft.tags.TagFile;

import java.util.ArrayList;
import java.util.List;

/** TagFile#remove over random decoded tag files and both constructors. */
final class TagFileRemoveCases implements RandomCases.CaseExecutor {
    private final CaseRecorder rec;

    TagFileRemoveCases(CaseRecorder rec) {
        this.rec = rec;
    }

    @Override
    public void run(JsonObject c) {
        JsonObject out = new JsonObject();
        out.addProperty("outcome", CaseRecorder.outcome(() -> {
            JsonObject parseOut = new JsonObject();
            parseOut.addProperty("outcome", CaseRecorder.outcome(() -> {
                DataResult<TagFile> res = TagFile.CODEC.parse(JsonOps.INSTANCE, buildFile(c));
                TagFile tf = res.getOrThrow(false, msg -> {
                    throw new IllegalStateException(msg);
                });
                parseOut.add("entries", strings(tf.entries()));
                parseOut.addProperty("replace", tf.replace());
                parseOut.add("remove", strings(tf.remove()));
            }));
            out.add("parse", parseOut);

            JsonObject ctor2 = c.getAsJsonObject("ctor2");
            JsonObject ctor2Out = new JsonObject();
            ctor2Out.addProperty("outcome", CaseRecorder.outcome(() -> {
                TagFile tf = new TagFile(entries(ctor2.getAsJsonArray("values")),
                        ctor2.get("replace").getAsBoolean());
                ctor2Out.add("entries", strings(tf.entries()));
                ctor2Out.addProperty("replace", tf.replace());
                ctor2Out.add("remove", strings(tf.remove()));
            }));
            out.add("ctor2", ctor2Out);

            if (!c.get("ctor3").isJsonNull()) {
                JsonObject ctor3 = c.getAsJsonObject("ctor3");
                JsonObject ctor3Out = new JsonObject();
                ctor3Out.addProperty("outcome", CaseRecorder.outcome(() -> {
                    TagFile tf = new TagFile(entries(ctor3.getAsJsonArray("values")),
                            ctor3.get("replace").getAsBoolean(), entries(ctor3.getAsJsonArray("remove")));
                    ctor3Out.add("entries", strings(tf.entries()));
                    ctor3Out.addProperty("replace", tf.replace());
                    ctor3Out.add("remove", strings(tf.remove()));
                    DataResult<JsonElement> encoded = TagFile.CODEC.encodeStart(JsonOps.INSTANCE, tf);
                    ctor3Out.addProperty("encodeOk", encoded.result().isPresent());
                    if (encoded.result().isPresent() && encoded.result().get().isJsonObject()) {
                        JsonObject enc = encoded.result().get().getAsJsonObject();
                        if (enc.has("remove") && enc.get("remove").isJsonArray()) {
                            JsonArray rem = new JsonArray();
                            for (JsonElement e : enc.getAsJsonArray("remove")) {
                                rem.add(e.toString());
                            }
                            ctor3Out.add("encodedRemove", rem);
                        } else {
                            ctor3Out.addProperty("encodedRemove", "absent");
                        }
                        ctor3Out.addProperty("encodedValuesCount",
                                enc.has("values") && enc.get("values").isJsonArray()
                                        ? enc.getAsJsonArray("values").size() : -1);
                        JsonObject reparseOut = new JsonObject();
                        reparseOut.addProperty("outcome", CaseRecorder.outcome(() -> {
                            TagFile re = TagFile.CODEC.parse(JsonOps.INSTANCE, enc).getOrThrow(false, msg -> {
                                throw new IllegalStateException(msg);
                            });
                            reparseOut.add("entries", strings(re.entries()));
                            reparseOut.add("remove", strings(re.remove()));
                            reparseOut.addProperty("replace", re.replace());
                        }));
                        ctor3Out.add("reparse", reparseOut);
                    }
                }));
                out.add("ctor3", ctor3Out);
            }
        }));
        rec.result("TagFile.remove", out);
    }

    private static JsonObject buildFile(JsonObject spec) {
        JsonObject json = new JsonObject();
        JsonArray values = new JsonArray();
        for (JsonElement e : spec.getAsJsonArray("values")) {
            values.add(entryJson(e));
        }
        json.add("values", values);
        if (spec.has("replace") && !spec.get("replace").isJsonNull()) {
            json.addProperty("replace", spec.get("replace").getAsBoolean());
        }
        if (spec.has("remove") && !spec.get("remove").isJsonNull()) {
            JsonArray remove = new JsonArray();
            for (JsonElement e : spec.getAsJsonArray("remove")) {
                remove.add(entryJson(e));
            }
            json.add("remove", remove);
        }
        return json;
    }

    private static JsonElement entryJson(JsonElement e) {
        if (e.isJsonPrimitive()) {
            return e;
        }
        JsonObject o = e.getAsJsonObject();
        JsonObject out = new JsonObject();
        out.addProperty("id", o.get("id").getAsString());
        if (o.has("required")) {
            out.addProperty("required", o.get("required").getAsBoolean());
        }
        return out;
    }

    private static List<TagEntry> entries(JsonArray array) {
        List<TagEntry> list = new ArrayList<>();
        for (JsonElement e : array) {
            list.add(TagEntry.CODEC.parse(JsonOps.INSTANCE, entryJson(e)).getOrThrow(false, msg -> {
                throw new IllegalStateException(msg);
            }));
        }
        return list;
    }

    private static JsonArray strings(List<TagEntry> entries) {
        JsonArray arr = new JsonArray();
        for (TagEntry e : entries) {
            arr.add(e.toString());
        }
        return arr;
    }
}
