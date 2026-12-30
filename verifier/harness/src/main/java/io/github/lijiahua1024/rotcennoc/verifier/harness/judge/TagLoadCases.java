package io.github.lijiahua1024.rotcennoc.verifier.harness.judge;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.mojang.datafixers.util.Either;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.AbstractPackResources;
import net.minecraft.server.packs.PackResources;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.resources.CloseableResourceManager;
import net.minecraft.server.packs.resources.IoSupplier;
import net.minecraft.server.packs.resources.MultiPackResourceManager;
import net.minecraft.tags.TagEntry;
import net.minecraft.tags.TagLoader;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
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
    private static final Method BUILD_SINGLE = findBuildSingle();

    private final CaseRecorder rec;

    TagLoadCases(CaseRecorder rec) {
        this.rec = rec;
    }

    private static Method findBuildSingle() {
        for (Method m : TagLoader.class.getDeclaredMethods()) {
            Class<?>[] params = m.getParameterTypes();
            if (params.length == 2
                    && params[0] == TagEntry.Lookup.class
                    && params[1] == List.class
                    && m.getReturnType() == Either.class) {
                m.setAccessible(true);
                return m;
            }
        }
        throw new IllegalStateException("Could not locate TagLoader#build(TagEntry.Lookup, List)");
    }

    @SuppressWarnings("unchecked")
    private static Either<Collection<TagLoader.EntryWithSource>, Collection<String>> invokeBuildSingle(
            TagLoader<String> loader,
            TagEntry.Lookup<String> lookup,
            List<TagLoader.EntryWithSource> entries) {
        try {
            return (Either<Collection<TagLoader.EntryWithSource>, Collection<String>>)
                    BUILD_SINGLE.invoke(loader, lookup, entries);
        } catch (InvocationTargetException e) {
            Throwable cause = e.getCause();
            if (cause instanceof RuntimeException re) {
                throw re;
            }
            if (cause instanceof Error err) {
                throw err;
            }
            throw new IllegalStateException("TagLoader#build failed", cause);
        } catch (IllegalAccessException e) {
            throw new IllegalStateException("TagLoader#build inaccessible", e);
        }
    }

    @Override
    public void run(JsonObject c) {
        String namespace = c.get("namespace").getAsString();
        String missingPrefix = c.get("missingPrefix").getAsString();
        String directory = c.get("directory").getAsString();
        boolean directBuild = c.has("directBuild") && c.get("directBuild").getAsBoolean();
        List<PackResources> packs = new ArrayList<>();
        for (JsonElement element : c.getAsJsonArray("packs")) {
            JsonObject pack = element.getAsJsonObject();
            Map<ResourceLocation, byte[]> files = new LinkedHashMap<>();
            for (Map.Entry<String, JsonElement> file : pack.getAsJsonObject("files").entrySet()) {
                files.put(new ResourceLocation(namespace, directory + "/" + file.getKey() + ".json"),
                        file.getValue().toString().getBytes(StandardCharsets.UTF_8));
            }
            packs.add(new CasePack(pack.get("id").getAsString(), namespace, files));
        }

        TagLoader<String> loader = new TagLoader<>(
                id -> id.getPath().startsWith(missingPrefix) ? Optional.empty() : Optional.of(id.toString()),
                directory);
        JsonObject result = new JsonObject();
        result.addProperty("outcome", CaseRecorder.outcome(() -> {
            try (CloseableResourceManager manager = new MultiPackResourceManager(PackType.SERVER_DATA, packs)) {
                Map<ResourceLocation, List<TagLoader.EntryWithSource>> loaded = loader.load(manager);
                result.add("loaded", describeLoaded(loaded));
                if (directBuild) {
                    Map<ResourceLocation, Collection<String>> built = new LinkedHashMap<>();
                    Map<ResourceLocation, List<TagLoader.EntryWithSource>> missing = new LinkedHashMap<>();
                    TagEntry.Lookup<String> lookup = new TagEntry.Lookup<>() {
                        @Override
                        public String element(ResourceLocation id) {
                            return id.getPath().startsWith(missingPrefix) ? null : id.toString();
                        }

                        @Override
                        public Collection<String> tag(ResourceLocation id) {
                            return built.get(id);
                        }
                    };
                    List<ResourceLocation> ordered = new ArrayList<>(loaded.keySet());
                    ordered.sort(Comparator.comparingInt(TagLoadCases::tagSuffixIndex)
                            .thenComparing(ResourceLocation::toString));
                    for (ResourceLocation id : ordered) {
                        Either<Collection<TagLoader.EntryWithSource>, Collection<String>> res =
                                invokeBuildSingle(loader, lookup, loaded.get(id));
                        res.ifLeft(miss -> missing.put(id, new ArrayList<>(miss)));
                        res.ifRight(vals -> built.put(id, vals));
                    }
                    result.add("built", describeBuilt(built));
                    result.add("missing", describeLoaded(missing));
                } else {
                    result.add("built", describeBuilt(loader.build(loaded)));
                }
            }
        }));
        rec.result("TagLoader.loadAndBuild", result);
    }

    private static int tagSuffixIndex(ResourceLocation id) {
        String path = id.getPath();
        int sep = path.lastIndexOf('_');
        if (sep < 0) {
            return Integer.MAX_VALUE;
        }
        try {
            return Integer.parseInt(path.substring(sep + 1));
        } catch (NumberFormatException ignored) {
            return Integer.MAX_VALUE;
        }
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
