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
 * Public runtime model of patches/manifest.json and patches/conflicts.json (D15, D17).
 */
public final class PatchManifest {
    public record AddedClassEntry(String moj, String inter, String action) {}
    public record SuperChange(String vanillaSuperInter, String forgeSuperMoj, String forgeSuperInter, String action) {}
    public record InterfaceEntry(String moj, String inter, String action) {}
    public record FieldEntry(String srg, String inter, String vanillaDescInter, String forgeDescInter, String action) {}
    public record MethodEntry(String srg, String inter, String descMoj, String descInter, String kind, String action, String source) {}
    public record WidenedMemberEntry(String srg, String inter, String descInter, int forgeAccess, String action) {}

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
            List<MethodEntry> methods,
            List<WidenedMemberEntry> widenedMethods,
            List<WidenedMemberEntry> widenedFields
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

    public record CoreModTarget(String mojClass, String interClass, List<String> methods) {}
    public record CoreModEntry(String id, String script, String action, List<CoreModTarget> targets) {}
    public record EnumExtenderEntry(String moj, String inter, List<String> createMethods, String action) {}
    public record ObjectHolderEntry(String moj, String inter, String scope, int fieldCount, String action) {}
    public record CapabilityTokenEntry(String moj, String inter, String action) {}

    public record LaunchTransforms(
            List<CoreModEntry> coremods,
            List<EnumExtenderEntry> runtimeEnumExtender,
            List<ObjectHolderEntry> objectHolderDefinalize,
            List<CapabilityTokenEntry> capabilityTokenSubclass
    ) {
        public static final LaunchTransforms EMPTY = new LaunchTransforms(List.of(), List.of(), List.of(), List.of());
    }

    private final List<AddedClassEntry> addedClasses;
    private final Map<String, ClassPatch> classesByInter;
    private final List<AccessTransformerEntry> accessTransformers;
    private final Map<String, List<AccessTransformerEntry>> atsByInterClass;
    private final LaunchTransforms launchTransforms;
    private final Set<String> activeConflictMethods;

    private PatchManifest(
            List<AddedClassEntry> addedClasses,
            Map<String, ClassPatch> classesByInter,
            List<AccessTransformerEntry> accessTransformers,
            LaunchTransforms launchTransforms,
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
        this.launchTransforms = launchTransforms != null ? launchTransforms : LaunchTransforms.EMPTY;
        this.activeConflictMethods = Collections.unmodifiableSet(activeConflictMethods);
    }

    public List<AddedClassEntry> addedClasses() { return addedClasses; }
    public Map<String, ClassPatch> classesByInter() { return classesByInter; }
    public List<AccessTransformerEntry> accessTransformers() { return accessTransformers; }
    public Map<String, List<AccessTransformerEntry>> atsByInterClass() { return atsByInterClass; }
    public LaunchTransforms launchTransforms() { return launchTransforms; }
    public Set<String> activeConflictMethods() { return activeConflictMethods; }

    public Set<String> allTargetInterClasses() {
        Set<String> set = new LinkedHashSet<>(classesByInter.keySet());
        set.addAll(atsByInterClass.keySet());
        for (CoreModEntry cm : launchTransforms.coremods()) {
            for (CoreModTarget t : cm.targets()) set.add(t.interClass());
        }
        for (EnumExtenderEntry ee : launchTransforms.runtimeEnumExtender()) {
            set.add(ee.inter());
        }
        for (ObjectHolderEntry oh : launchTransforms.objectHolderDefinalize()) {
            if ("vanilla".equals(oh.scope())) set.add(oh.inter());
        }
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
                    String src = mo.has("source") ? mo.get("source").getAsString() : "patch";
                    methods.add(new MethodEntry(
                            mo.get("srg").getAsString(),
                            mo.get("inter").getAsString(),
                            mo.get("desc_moj").getAsString(),
                            mo.get("desc_inter").getAsString(),
                            mo.get("kind").getAsString(),
                            mo.get("action").getAsString(),
                            src
                    ));
                }
            }

            List<WidenedMemberEntry> widenedMethods = new ArrayList<>();
            if (o.has("widened_methods")) {
                for (JsonElement we : o.getAsJsonArray("widened_methods")) {
                    JsonObject wo = we.getAsJsonObject();
                    widenedMethods.add(new WidenedMemberEntry(
                            wo.get("srg").getAsString(),
                            wo.get("inter").getAsString(),
                            wo.get("desc_inter").getAsString(),
                            wo.get("forge_access").getAsInt(),
                            wo.get("action").getAsString()
                    ));
                }
            }

            List<WidenedMemberEntry> widenedFields = new ArrayList<>();
            if (o.has("widened_fields")) {
                for (JsonElement we : o.getAsJsonArray("widened_fields")) {
                    JsonObject wo = we.getAsJsonObject();
                    widenedFields.add(new WidenedMemberEntry(
                            wo.get("srg").getAsString(),
                            wo.get("inter").getAsString(),
                            wo.get("desc_inter").getAsString(),
                            wo.get("forge_access").getAsInt(),
                            wo.get("action").getAsString()
                    ));
                }
            }

            classesByInter.put(inter, new ClassPatch(moj, inter, forgeAccess, copySig, sc, ifaces, addedFields, changedFields, superseded, methods, widenedMethods, widenedFields));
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

        LaunchTransforms lt = parseLaunchTransforms(mRoot);
        return new PatchManifest(addedClasses, classesByInter, ats, lt, activeConflicts);
    }

    private static LaunchTransforms parseLaunchTransforms(JsonObject mRoot) {
        if (!mRoot.has("launch_transforms") || !mRoot.get("launch_transforms").isJsonObject()) {
            return LaunchTransforms.EMPTY;
        }
        JsonObject ltObj = mRoot.getAsJsonObject("launch_transforms");

        List<CoreModEntry> coremods = new ArrayList<>();
        if (ltObj.has("coremods") && ltObj.get("coremods").isJsonArray()) {
            for (JsonElement el : ltObj.getAsJsonArray("coremods")) {
                JsonObject o = el.getAsJsonObject();
                List<CoreModTarget> targets = new ArrayList<>();
                if (o.has("targets") && o.get("targets").isJsonArray()) {
                    for (JsonElement tel : o.getAsJsonArray("targets")) {
                        JsonObject to = tel.getAsJsonObject();
                        List<String> ms = new ArrayList<>();
                        if (to.has("methods") && to.get("methods").isJsonArray()) {
                            for (JsonElement mel : to.getAsJsonArray("methods")) {
                                ms.add(mel.getAsString());
                            }
                        }
                        targets.add(new CoreModTarget(
                                to.get("moj").getAsString(),
                                to.get("inter").getAsString(),
                                Collections.unmodifiableList(ms)
                        ));
                    }
                }
                coremods.add(new CoreModEntry(
                        o.get("id").getAsString(),
                        o.get("script").getAsString(),
                        o.get("action").getAsString(),
                        Collections.unmodifiableList(targets)
                ));
            }
        }

        List<EnumExtenderEntry> enums = new ArrayList<>();
        if (ltObj.has("runtime_enum_extender") && ltObj.get("runtime_enum_extender").isJsonArray()) {
            for (JsonElement el : ltObj.getAsJsonArray("runtime_enum_extender")) {
                JsonObject o = el.getAsJsonObject();
                List<String> creates = new ArrayList<>();
                if (o.has("create_methods") && o.get("create_methods").isJsonArray()) {
                    for (JsonElement cel : o.getAsJsonArray("create_methods")) {
                        creates.add(cel.getAsString());
                    }
                }
                enums.add(new EnumExtenderEntry(
                        o.get("moj").getAsString(),
                        o.get("inter").getAsString(),
                        Collections.unmodifiableList(creates),
                        o.get("action").getAsString()
                ));
            }
        }

        List<ObjectHolderEntry> objHolders = new ArrayList<>();
        if (ltObj.has("object_holder_definalize") && ltObj.get("object_holder_definalize").isJsonArray()) {
            for (JsonElement el : ltObj.getAsJsonArray("object_holder_definalize")) {
                JsonObject o = el.getAsJsonObject();
                objHolders.add(new ObjectHolderEntry(
                        o.get("moj").getAsString(),
                        o.get("inter").getAsString(),
                        o.get("scope").getAsString(),
                        o.get("field_count").getAsInt(),
                        o.get("action").getAsString()
                ));
            }
        }

        List<CapabilityTokenEntry> capTokens = new ArrayList<>();
        if (ltObj.has("capability_token_subclass") && ltObj.get("capability_token_subclass").isJsonArray()) {
            for (JsonElement el : ltObj.getAsJsonArray("capability_token_subclass")) {
                JsonObject o = el.getAsJsonObject();
                capTokens.add(new CapabilityTokenEntry(
                        o.get("moj").getAsString(),
                        o.get("inter").getAsString(),
                        o.get("action").getAsString()
                ));
            }
        }

        return new LaunchTransforms(
                Collections.unmodifiableList(coremods),
                Collections.unmodifiableList(enums),
                Collections.unmodifiableList(objHolders),
                Collections.unmodifiableList(capTokens)
        );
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
