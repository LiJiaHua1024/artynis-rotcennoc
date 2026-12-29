package io.github.lijiahua1024.rotcennoc.verifier.harness.judge;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.JsonOps;
import com.mojang.serialization.Lifecycle;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryCodecs;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** RegistryCodecs#fullCodec: valid registry maps only (D31 keeps Fabric FailSoftMapCodec behaviour). */
final class RegistryCodecsCases implements RandomCases.CaseExecutor {
    private final CaseRecorder rec;

    RegistryCodecsCases(CaseRecorder rec) {
        this.rec = rec;
    }

    @Override
    public void run(JsonObject c) {
        JsonObject out = new JsonObject();
        out.addProperty("outcome", CaseRecorder.outcome(() -> {
            ResourceKey<Registry<Integer>> regKey = ResourceKey.createRegistryKey(
                    new ResourceLocation(TestMod.MOD_ID, "judge_" + c.get("path").getAsString()));
            Codec<Registry<Integer>> codec = RegistryCodecs.fullCodec(regKey, Lifecycle.stable(), Codec.INT);
            JsonObject input = new JsonObject();
            for (Map.Entry<String, JsonElement> e : c.getAsJsonObject("entries").entrySet()) {
                input.add(e.getKey(), e.getValue());
            }
            DataResult<Registry<Integer>> parsed = codec.parse(JsonOps.INSTANCE, input);
            out.addProperty("success", parsed.result().isPresent());
            out.addProperty("error", parsed.error().isPresent());
            Registry<Integer> reg = parsed.result().orElse(null);
            out.addProperty("present", reg != null);
            if (reg != null) {
                List<String> keys = new ArrayList<>();
                for (ResourceLocation k : reg.keySet()) {
                    keys.add(k.toString());
                }
                keys.sort(String::compareTo);
                JsonObject entries = new JsonObject();
                for (String k : keys) {
                    entries.addProperty(k, reg.get(new ResourceLocation(k)));
                }
                out.add("parsed", entries);
                DataResult<JsonElement> encoded = encodeRegistry(codec, reg);
                out.addProperty("encodeOk", encoded.result().isPresent());
                if (encoded.result().isPresent() && encoded.result().get().isJsonObject()) {
                    JsonObject enc = encoded.result().get().getAsJsonObject();
                    List<String> ekeys = new ArrayList<>(enc.keySet());
                    ekeys.sort(String::compareTo);
                    JsonObject norm = new JsonObject();
                    for (String k : ekeys) {
                        norm.add(k, enc.get(k));
                    }
                    out.add("encoded", norm);
                }
            }
        }));
        rec.result("RegistryCodecs.fullCodec", out);
    }

    private static DataResult<JsonElement> codecEncode(Codec<Registry<Integer>> codec, Registry<Integer> reg) {
        return codec.encodeStart(JsonOps.INSTANCE, reg);
    }
}
