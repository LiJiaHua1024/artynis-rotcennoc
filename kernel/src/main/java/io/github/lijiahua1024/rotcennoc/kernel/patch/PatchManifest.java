package io.github.lijiahua1024.rotcennoc.kernel.patch;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

/**
 * Public runtime model of patches/manifest.json and patches/conflicts.json (D15).
 */
public final class PatchManifest {
    public record AddedClassEntry(String moj, String inter, String action) {}
    public record SuperChange(String vanillaSuperInter, String forgeSuperMoj, String forgeSuperInter, String action) {}
    public record InterfaceEntry(String moj, String inter, String action) {}
    public record FieldEntry(String srg, String inter, String vanillaDescInter, String forgeDescInter, String action) {}
    public record MethodEntry(String srg, String inter, String descMoj, String descInter, String kind, String action) {}

    public record ClassPatch(
            String moj,
            String inter,
            Integer forgeAccess,
            boolean copySignature,
            SuperChange superChange,
            List<InterfaceEntry> addedInterfaces,
            List<FieldEntry> addedFields,
            List<FieldEntry> changedFields,
            List<String> supersededVanillaMethods,
            List<MethodEntry> methods
    ) {}

    public record AccessTransformerEntry(
            String raw,
            String modifier,
            String mojClass,
            String interClass,
            String memberKind,
            String srgMember,
            String interMember,
            String descInter,
            String action
    ) {}

    private final List<AddedClassEntry> addedClasses;
    private final Map<String, ClassPatch> classesByInter;
    private final List<AccessTransformerEntry> accessTransformers;
    private final Map<String, List<AccessTransformerEntry>> atsByInterClass;
    private final Set<String> activeConflictMethods;

    private PatchManifest(
            List<AddedClassEntry> addedClasses,
            Map<String, ClassPatch> classesByInter,
            List<AccessTransformerEntry> accessTransformers,
            Set<String> activeConflictMethods
    ) {
        this.addedClasses = Collections.unmodifiableList(addedClasses);
        this.classesByInter = Collections.unmodifiableMap(classesByInter);
        this.accessTransformers = Collections.unmodifiableList(accessTransformers);
        Map<String, List<AccessTransformerEntry>> byCls = new LinkedHashMap<>();
        for (AccessTransformerEntry at : accessTransformers) {
            byCls.computeIfAbsent(at.interClass(), k -> new ArrayList<>()).add(at);
        }
        this.atsByInterClass = Collections.unmodifiableMap(byCls);
        this.activeConflictMethods = Collections.unmodifiableSet(activeConflictMethods);
    }

    public List<AddedClassEntry> addedClasses() { return addedClasses; }
    public Map<String, ClassPatch> classesByInter() { return classesByInter; }
    public List<AccessTransformerEntry> accessTransformers() { return accessTransformers; }
    public Map<String, List<AccessTransformerEntry>> atsByInterClass() { return atsByInterClass; }
    public Set<String> activeConflictMethods() { return activeConflictMethods; }

    public Set<String> allTargetInterClasses() {
        Set<String> set = new LinkedHashSet<>(classesByInter.keySet());
        set.addAll(atsByInterClass.keySet());
        return set;
    }

    public static PatchManifest load(String manifestOverridePath, String conflictsOverridePath) throws IOException {
        String manifestJson = readTextOrResource(manifestOverridePath, "/artynis/manifest.json", "patches/manifest.json");
        String conflictsJson = readTextOrResource(conflictsOverridePath, "/artynis/conflicts.json", "patches/conflicts.json");

        JsonObject mRoot = JsonParser.parseString(manifestJson).getAsJsonObject();
        JsonObject cRoot = JsonParser.parseString(conflictsJson).getAsJsonObject();

        Set<String> activeConflicts = new LinkedHashSet<>();
        if (cRoot.has("conflicts")) {
            for (JsonElement el : cRoot.getAsJsonArray("conflicts")) {
                JsonObject o = el.getAsJsonObject();
                if (o.has("active") && o.get("active").getAsBoolean()) {
                    activeConflicts.add(o.get("method_inter").getAsString());
                }
            }
        }

        List<AddedClassEntry> addedClasses = new ArrayList<>();
        if (mRoot.has("added_classes")) {
            for (JsonElement el : mRoot.getAsJsonArray("added_classes")) {
                JsonObject o = el.getAsJsonObject();
                addedClasses.add(new AddedClassEntry(
                        o.get("moj").getAsString(),
                        o.get("inter").getAsString(),
                        o.get("action").getAsString()
                ));
            }
        }

        Map<String, ClassPatch> classesByInter = new LinkedHashMap<>();
        for (JsonElement el : mRoot.getAsJsonArray("classes")) {
            JsonObject o = el.getAsJsonObject();
            String moj = o.get("moj").getAsString();
            String inter = o.get("inter").getAsString();
            Integer forgeAccess = o.has("forge_access") ? o.get("forge_access").getAsInt() : null;
            boolean copySig = o.has("copy_signature") && o.get("copy_signature").getAsBoolean();

            SuperChange sc = null;
            if (o.has("super_change")) {
                JsonObject s = o.getAsJsonObject("super_change");
                sc = new SuperChange(
                        s.get("vanilla_super_inter").getAsString(),
                        s.get("forge_super_moj").getAsString(),
                        s.get("forge_super_inter").getAsString(),
                        s.get("action").getAsString()
                );
            }

            List<InterfaceEntry> ifaces = new ArrayList<>();
            if (o.has("added_interfaces")) {
                for (JsonElement ie : o.getAsJsonArray("added_interfaces")) {
                    JsonObject io = ie.getAsJsonObject();
                    ifaces.add(new InterfaceEntry(io.get("moj").getAsString(), io.get("inter").getAsString(), io.get("action").getAsString()));
                }
            }

            List<FieldEntry> addedFields = new ArrayList<>();
            if (o.has("added_fields")) {
                for (JsonElement fe : o.getAsJsonArray("added_fields")) {
                    JsonObject fo = fe.getAsJsonObject();
                    addedFields.add(new FieldEntry(
                            fo.get("srg").getAsString(), fo.get("inter").getAsString(),
                            null, fo.get("desc_inter").getAsString(), fo.get("action").getAsString()
                    ));
                }
            }

            List<FieldEntry> changedFields = new ArrayList<>();
            if (o.has("changed_fields")) {
                for (JsonElement fe : o.getAsJsonArray("changed_fields")) {
                    JsonObject fo = fe.getAsJsonObject();
                    changedFields.add(new FieldEntry(
                            fo.get("srg").getAsString(), fo.get("inter").getAsString(),
                            fo.get("vanilla_desc_inter").getAsString(), fo.get("forge_desc_inter").getAsString(),
                            fo.get("action").getAsString()
                    ));
                }
            }

            List<String> superseded = new ArrayList<>();
            if (o.has("superseded_vanilla_methods")) {
                JsonArray arr = o.getAsJsonArray("superseded_vanilla_methods");
                for (JsonElement se : arr) superseded.add(se.getAsString());
            }

            List<MethodEntry> methods = new ArrayList<>();
            if (o.has("methods")) {
                for (JsonElement me : o.getAsJsonArray("methods")) {
                    JsonObject mo = me.getAsJsonObject();
                    methods.add(new MethodEntry(
                            mo.get("srg").getAsString(),
                            mo.get("inter").getAsString(),
                            mo.get("desc_moj").getAsString(),
                            mo.get("desc_inter").getAsString(),
                            mo.get("kind").getAsString(),
                            mo.get("action").getAsString()
                    ));
                }
            }

            classesByInter.put(inter, new ClassPatch(moj, inter, forgeAccess, copySig, sc, ifaces, addedFields, changedFields, superseded, methods));
        }

        List<AccessTransformerEntry> ats = new ArrayList<>();
        if (mRoot.has("access_transformers")) {
            for (JsonElement el : mRoot.getAsJsonArray("access_transformers")) {
                JsonObject o = el.getAsJsonObject();
                ats.add(new AccessTransformerEntry(
                        o.get("raw").getAsString(),
                        o.get("modifier").getAsString(),
                        o.get("moj_class").getAsString(),
                        o.get("inter_class").getAsString(),
                        o.get("member_kind").getAsString(),
                        o.has("srg_member") ? o.get("srg_member").getAsString() : null,
                        o.has("inter_member") ? o.get("inter_member").getAsString() : null,
                        o.has("desc_inter") ? o.get("desc_inter").getAsString() : null,
                        o.get("action").getAsString()
                ));
            }
        }

        return new PatchManifest(addedClasses, classesByInter, ats, activeConflicts);
    }

    private static String readTextOrResource(String overridePath, String classpathResource, String repoRelativeFallback) throws IOException {
        if (overridePath != null && !overridePath.isBlank()) {
            return Files.readString(Path.of(overridePath), StandardCharsets.UTF_8);
        }
        try (InputStream is = PatchManifest.class.getResourceAsStream(classpathResource)) {
            if (is != null) {
                return new String(is.readAllBytes(), StandardCharsets.UTF_8);
            }
        }
        Path cur = Path.of("").toAbsolutePath().normalize();
        for (int i = 0; i < 5 && cur != null; i++) {
            Path cand = cur.resolve(repoRelativeFallback);
            if (Files.isRegularFile(cand)) {
                return Files.readString(cand, StandardCharsets.UTF_8);
            }
            cur = cur.getParent();
        }
        throw new IOException("Could not locate " + classpathResource + " or " + repoRelativeFallback);
    }
}
