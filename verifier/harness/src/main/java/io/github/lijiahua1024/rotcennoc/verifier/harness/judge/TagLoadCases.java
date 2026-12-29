package io.github.lijiahua1024.rotcennoc.verifier.harness.judge;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.AbstractPackResources;
import net.minecraft.server.packs.PackResources;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.resources.CloseableResourceManager;
import net.minecraft.server.packs.resources.IoSupplier;
import net.minecraft.server.packs.resources.MultiPackResourceManager;
import net.minecraft.tags.TagLoader;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** TagLoader#load + build over random in-memory data packs. */
final class TagLoadCases implements RandomCases.CaseExecutor {
    private static final String DIRECTORY = "tags/rc_things";

    private final CaseRecorder rec;

    TagLoadCases(CaseRecorder rec) {
        this.rec = rec;
    }

    @Override
    public void run(JsonObject c) {
        String namespace = c.get("namespace").getAsString();
        String missingPrefix = c.get("missingPrefix").getAsString();
        List<PackResources> packs = new ArrayList<>();
        for (JsonElement element : c.getAsJsonArray("packs")) {
            JsonObject pack = element.getAsJsonObject();
            Map<ResourceLocation, byte[]> files = new LinkedHashMap<>();
            for (Map.Entry<String, JsonElement> file : pack.getAsJsonObject("files").entrySet()) {
                files.put(new ResourceLocation(namespace, DIRECTORY + "/" + file.getKey() + ".json"),
                        file.getValue().toString().getBytes(StandardCharsets.UTF_8));
            }
            packs.add(new CasePack(pack.get("id").getAsString(), namespace, files));
        }

        TagLoader<String> loader = new TagLoader<>(
                id -> id.getPath().startsWith(missingPrefix) ? Optional.empty() : Optional.of(id.toString()),
                DIRECTORY);
        JsonObject result = new JsonObject();
        result.addProperty("outcome", CaseRecorder.outcome(() -> {
            try (CloseableResourceManager manager = new MultiPackResourceManager(PackType.SERVER_DATA, packs)) {
                Map<ResourceLocation, List<TagLoader.EntryWithSource>> loaded = loader.load(manager);
                result.add("loaded", describeLoaded(loaded));
                result.add("built", describeBuilt(loader.build(loaded)));
            }
        }));
        rec.result("TagLoader.loadAndBuild", result);
    }

    private static JsonObject describeLoaded(Map<ResourceLocation, List<TagLoader.EntryWithSource>> loaded) {
        JsonObject out = new JsonObject();
        for (ResourceLocation id : sorted(loaded.keySet())) {
            JsonArray entries = new JsonArray();
            for (TagLoader.EntryWithSource e : loaded.get(id)) {
                entries.add(e.entry().toString() + "@" + e.source() + "#rem=" + e.remove());
            }
            out.add(id.toString(), entries);
        }
        return out;
    }

    private static JsonObject describeBuilt(Map<ResourceLocation, Collection<String>> built) {
        JsonObject out = new JsonObject();
        for (ResourceLocation id : sorted(built.keySet())) {
            JsonArray values = new JsonArray();
            built.get(id).forEach(values::add);
            out.add(id.toString(), values);
        }
        return out;
    }

    private static List<ResourceLocation> sorted(Set<ResourceLocation> ids) {
        List<ResourceLocation> list = new ArrayList<>(ids);
        list.sort(Comparator.comparing(ResourceLocation::toString));
        return list;
    }

    private static final class CasePack extends AbstractPackResources {
        private final String namespace;
        private final Map<ResourceLocation, byte[]> files;

        CasePack(String id, String namespace, Map<ResourceLocation, byte[]> files) {
            super(id, true);
            this.namespace = namespace;
            this.files = files;
        }

        @Override
        public IoSupplier<InputStream> getRootResource(String... elements) {
            return null;
        }

        @Override
        public IoSupplier<InputStream> getResource(PackType type, ResourceLocation location) {
            byte[] data = type == PackType.SERVER_DATA ? files.get(location) : null;
            return data == null ? null : () -> new ByteArrayInputStream(data);
        }

        @Override
        public void listResources(PackType type, String requestedNamespace, String path, ResourceOutput output) {
            if (type != PackType.SERVER_DATA || !namespace.equals(requestedNamespace)) {
                return;
            }
            String prefix = path.isEmpty() ? "" : path + "/";
            for (Map.Entry<ResourceLocation, byte[]> file : files.entrySet()) {
                if (file.getKey().getPath().startsWith(prefix)) {
                    byte[] data = file.getValue();
                    output.accept(file.getKey(), () -> new ByteArrayInputStream(data));
                }
            }
        }

        @Override
        public Set<String> getNamespaces(PackType type) {
            return type == PackType.SERVER_DATA ? Set.of(namespace) : Set.of();
        }

        @Override
        public void close() {
        }
    }
}
