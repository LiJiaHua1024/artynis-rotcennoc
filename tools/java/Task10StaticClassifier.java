import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.lijiahua1024.rotcennoc.kernel.KernelConfig;
import io.github.lijiahua1024.rotcennoc.kernel.patch.PatchEngine;
import io.github.lijiahua1024.rotcennoc.kernel.patch.PatchManifest;
import io.github.lijiahua1024.rotcennoc.kernel.remap.SrgToIntermediaryMapper;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.commons.ClassRemapper;
import org.objectweb.asm.commons.Remapper;
import org.objectweb.asm.tree.*;
import org.objectweb.asm.tree.analysis.*;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipInputStream;

/**
 * PilotAnalyzer-equivalent static Mixin conflict classifier for Task 10.
 *
 * Uses the exact runtime PatchEngine + PatchManifest + SrgToIntermediaryMapper to build paired
 * (vanilla Intermediary, Forge-patched Intermediary) ClassNodes for every Forge-modified class,
 * then simulates Sponge Mixin + MixinExtras injection point resolution & ASM exact-type LVT frame
 * analysis across every Fabric mod jar in the requested split. Supplements runtime Mixin audit to
 * catch injections that still apply on Forge bytecode but land at a different position (e.g.
 * shifted ordinal, changed RETURN count, changed match count, or shifted @ModifyVariable/@Local).
 */
public final class Task10StaticClassifier {

    private static final String V_UNAFFECTED = "UNAFFECTED";
    private static final String V_BROKEN = "BROKEN";
    private static final String V_POSITION_SHIFTED = "POSITION_SHIFTED";
    private static final String V_OVERWRITE = "OVERWRITE";
    private static final String V_UNKNOWN = "UNKNOWN";

    private static final Map<String, String> MIXIN_ANNS = Map.ofEntries(
            Map.entry("Lorg/spongepowered/asm/mixin/injection/Inject;", "@Inject"),
            Map.entry("Lorg/spongepowered/asm/mixin/injection/Redirect;", "@Redirect"),
            Map.entry("Lorg/spongepowered/asm/mixin/injection/ModifyArg;", "@ModifyArg"),
            Map.entry("Lorg/spongepowered/asm/mixin/injection/ModifyArgs;", "@ModifyArgs"),
            Map.entry("Lorg/spongepowered/asm/mixin/injection/ModifyVariable;", "@ModifyVariable"),
            Map.entry("Lorg/spongepowered/asm/mixin/injection/ModifyConstant;", "@ModifyConstant"),
            Map.entry("Lorg/spongepowered/asm/mixin/Overwrite;", "@Overwrite"),
            Map.entry("Lcom/llamalad7/mixinextras/injector/wrapoperation/WrapOperation;", "@WrapOperation"),
            Map.entry("Lcom/llamalad7/mixinextras/injector/v2/WrapWithCondition;", "@WrapWithCondition"),
            Map.entry("Lcom/llamalad7/mixinextras/injector/WrapWithCondition;", "@WrapWithCondition"),
            Map.entry("Lcom/llamalad7/mixinextras/injector/ModifyExpressionValue;", "@ModifyExpressionValue"),
            Map.entry("Lcom/llamalad7/mixinextras/injector/ModifyReturnValue;", "@ModifyReturnValue"),
            Map.entry("Lcom/llamalad7/mixinextras/injector/ModifyReceiver;", "@ModifyReceiver"),
            Map.entry("Lcom/llamalad7/mixinextras/injector/wrapmethod/WrapMethod;", "@WrapMethod")
    );

    private static Map<String, List<String>> INTER_PARENTS = Collections.emptyMap();

    static final class Refmap {
        final Map<String, Map<String, String>> mappings = new HashMap<>();

        static Refmap parse(String jsonText) {
            Refmap r = new Refmap();
            try {
                JsonObject root = JsonParser.parseString(jsonText).getAsJsonObject();
                if (root.has("mappings") && root.get("mappings").isJsonObject()) {
                    loadSection(r, root.getAsJsonObject("mappings"));
                }
                if (root.has("data") && root.get("data").isJsonObject()) {
                    JsonObject data = root.getAsJsonObject("data");
                    if (data.has("named:intermediary") && data.get("named:intermediary").isJsonObject()) {
                        loadSection(r, data.getAsJsonObject("named:intermediary"));
                    }
                }
            } catch (Exception ignored) {}
            return r;
        }

        private static void loadSection(Refmap r, JsonObject obj) {
            for (Map.Entry<String, JsonElement> e : obj.entrySet()) {
                if (!e.getValue().isJsonObject()) continue;
                Map<String, String> m = r.mappings.computeIfAbsent(e.getKey(), k -> new HashMap<>());
                for (Map.Entry<String, JsonElement> me : e.getValue().getAsJsonObject().entrySet()) {
                    if (me.getValue().isJsonPrimitive()) {
                        m.put(me.getKey(), me.getValue().getAsString());
                    }
                }
            }
        }

        String remap(String mixinClass, String raw) {
            if (raw == null) return null;
            Map<String, String> m = mappings.get(mixinClass);
            if (m != null && m.containsKey(raw)) return m.get(raw);
            m = mappings.get(mixinClass.replace('/', '.'));
            if (m != null && m.containsKey(raw)) return m.get(raw);
            return raw;
        }
    }

    static final class AtSpec {
        String value;
        String target;
        int ordinal = -1;
        int opcode = -1;
        String shift = "NONE";
        final List<String> args = new ArrayList<>();
        String sliceId = "";
    }

    static final class SliceSpec {
        String id = "";
        AtSpec from;
        AtSpec to;
    }

    static final class ConstantSpec {
        boolean hasInt, hasFloat, hasLong, hasDouble, hasString, hasClass, hasNull;
        int intVal;
        float floatVal;
        long longVal;
        double doubleVal;
        String stringVal;
        String classVal;
        int ordinal = -1;
        final List<String> expandZeroConditions = new ArrayList<>();
        String sliceId = "";
    }

    static final class TargetMember {
        String owner;
        String name;
        String desc;
        boolean isField;
    }

    record StaticFinding(
            String modSlug,
            boolean isRenderMod,
            String mixinConfig,
            String mixinClass,
            String handlerName,
            String handlerDesc,
            String annotation,
            String targetClass,
            String targetMethod,
            String methodKey,
            boolean inActiveConflictList,
            String injectionPoint,
            String verdict,
            String failureCategory,
            String detail
    ) {}

    public static void main(String[] args) throws Exception {
        if (args.length < 4) {
            System.err.println("Usage: Task10StaticClassifier <manifest.json> <conflicts.json> <mod_list.json> <out.json>");
            System.exit(2);
        }
        String manifestPath = args[0];
        String conflictsPath = args[1];
        Path modListPath = Path.of(args[2]);
        Path outPath = Path.of(args[3]);

        long t0 = System.currentTimeMillis();
        PatchManifest manifest = PatchManifest.load(manifestPath, conflictsPath);
        SrgToIntermediaryMapper mapper = new SrgToIntermediaryMapper();
        mapper.load(
                KernelConfig.mojangMappingsPath(),
                KernelConfig.mcpConfigZipPath(),
                KernelConfig.intermediaryJarPath(),
                KernelConfig.vanillaSrgClientJar(),
                KernelConfig.vanillaSrgServerJar(),
                KernelConfig.forgeClientJar(),
                KernelConfig.forgeUniversalJar()
        );
        Remapper srgToInter = mapper.createRemapper();
        PatchEngine engine = new PatchEngine(manifest, mapper, srgToInter);

        // Build Intermediary hierarchy for ExactTypeInterpreter
        Map<String, List<String>> interParents = new HashMap<>();
        loadInterHierarchy(KernelConfig.vanillaSrgClientJar(), srgToInter, interParents);
        loadInterHierarchy(KernelConfig.vanillaSrgServerJar(), srgToInter, interParents);
        loadInterHierarchy(KernelConfig.forgeClientJar(), srgToInter, interParents);
        INTER_PARENTS = interParents;

        // Load vanilla Intermediary ClassNodes and exact PatchEngine-transformed ClassNodes
        Map<String, byte[]> vanillaSrgBytes = loadSrgBytes(
                KernelConfig.vanillaSrgClientJar(),
                KernelConfig.vanillaSrgServerJar()
        );
        Map<String, ClassNode> vanillaInter = new HashMap<>();
        Map<String, ClassNode> forgeInter = new HashMap<>();
        Set<String> modifiedMethods = new HashSet<>();

        for (String interCls : engine.targetInternalClasses()) {
            String moj = mapper.interToMoj(interCls);
            byte[] vb = vanillaSrgBytes.get(moj);
            if (vb == null) continue;
            ClassNode vcn = remapToInter(vb, srgToInter);
            ClassNode fcn = remapToInter(vb, srgToInter);
            PatchEngine.TransformResult tr = engine.transformClassNode(fcn);
            if (!tr.changed()) continue;
            vanillaInter.put(interCls, vcn);
            forgeInter.put(interCls, fcn);

            // Identify every method whose bytecode changed between vanilla and Forge-patched
            Map<String, MethodNode> vBySig = new HashMap<>();
            for (MethodNode mn : vcn.methods) vBySig.put(mn.name + mn.desc, mn);
            Map<String, MethodNode> fBySig = new HashMap<>();
            for (MethodNode mn : fcn.methods) fBySig.put(mn.name + mn.desc, mn);

            PatchManifest.ClassPatch cp = manifest.classesByInter().get(interCls);
            if (cp != null) {
                for (PatchManifest.MethodEntry me : cp.methods()) {
                    if ("replace".equals(me.action())) {
                        modifiedMethods.add(interCls + "#" + me.inter() + me.descInter());
                    }
                }
                for (String sup : cp.supersededVanillaMethods()) {
                    modifiedMethods.add(interCls + "#" + sup);
                }
            }
            // Also include any D17 coremod-modified vanilla methods
            for (Map.Entry<String, MethodNode> e : vBySig.entrySet()) {
                MethodNode fm = fBySig.get(e.getKey());
                if (fm == null || !insnsEqual(e.getValue(), fm)) {
                    modifiedMethods.add(interCls + "#" + e.getKey());
                }
            }
        }

        // Collect Fabric API sub-mod IDs to avoid double-counting bundled Fabric API jars
        Set<String> fapiSubIds = new HashSet<>();
        JsonObject reqObj = JsonParser.parseString(Files.readString(modListPath, StandardCharsets.UTF_8)).getAsJsonObject();
        if (reqObj.has("fabric_api_jar") && reqObj.get("fabric_api_jar").isJsonPrimitive()) {
            Path fapiPath = Path.of(reqObj.get("fabric_api_jar").getAsString());
            if (Files.isRegularFile(fapiPath)) {
                collectModIdsRecursive(Files.readAllBytes(fapiPath), fapiSubIds);
            }
        }

        List<StaticFinding> findings = new ArrayList<>();
        Set<String> seenKeys = new HashSet<>();
        int[] stats = new int[3];
        for (JsonElement el : reqObj.getAsJsonArray("mods")) {
            JsonObject m = el.getAsJsonObject();
            String slug = m.get("slug").getAsString();
            boolean isRender = m.get("is_render_mod").getAsBoolean();
            Path jarPath = Path.of(m.get("jar_path").getAsString());
            if (!Files.isRegularFile(jarPath)) continue;
            scanModJar(
                    Files.readAllBytes(jarPath), slug, isRender, fapiSubIds,
                    modifiedMethods, manifest.activeConflictMethods(),
                    vanillaInter, forgeInter, findings, seenKeys, stats
            );
        }

        JsonObject out = new JsonObject();
        out.addProperty("elapsed_ms", System.currentTimeMillis() - t0);
        out.addProperty("modified_methods_count", modifiedMethods.size());
        out.addProperty("active_conflict_methods_count", manifest.activeConflictMethods().size());
        out.addProperty("jars_scanned", stats[0]);
        out.addProperty("mixin_classes_scanned", stats[1]);
        out.addProperty("total_injections_scanned", stats[2]);
        out.addProperty("overlap_count", findings.size());

        JsonArray arr = new JsonArray();
        for (StaticFinding f : findings) {
            JsonObject o = new JsonObject();
            o.addProperty("mod_slug", f.modSlug());
            o.addProperty("is_render_mod", f.isRenderMod());
            o.addProperty("mixin_config", f.mixinConfig());
            o.addProperty("mixin_class", f.mixinClass().replace('/', '.'));
            o.addProperty("handler_name", f.handlerName());
            o.addProperty("handler_desc", f.handlerDesc());
            o.addProperty("annotation", f.annotation());
            o.addProperty("target_class", f.targetClass().replace('/', '.'));
            o.addProperty("target_method", f.targetMethod());
            o.addProperty("method_key", f.methodKey());
            o.addProperty("in_active_conflict_list", f.inActiveConflictList());
            o.addProperty("injection_point", f.injectionPoint());
            o.addProperty("verdict", f.verdict());
            o.addProperty("failure_category", f.failureCategory());
            o.addProperty("detail", f.detail());
            arr.add(o);
        }
        out.add("findings", arr);

        Files.createDirectories(outPath.getParent());
        Files.writeString(outPath, new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create().toJson(out), StandardCharsets.UTF_8);
        System.out.printf(
                "[Task10StaticClassifier] modifiedMethods=%d jars=%d mixins=%d inj=%d overlaps=%d in %dms -> %s%n",
                modifiedMethods.size(), stats[0], stats[1], stats[2], findings.size(),
                System.currentTimeMillis() - t0, outPath
        );
    }

    private static void collectModIdsRecursive(byte[] jarBytes, Set<String> out) {
        try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(jarBytes))) {
            ZipEntry ze;
            while ((ze = zis.getNextEntry()) != null) {
                if (ze.isDirectory()) continue;
                String name = ze.getName();
                if ("fabric.mod.json".equals(name)) {
                    try {
                        JsonObject fmj = JsonParser.parseString(new String(zis.readAllBytes(), StandardCharsets.UTF_8)).getAsJsonObject();
                        if (fmj.has("id")) out.add(fmj.get("id").getAsString());
                    } catch (Exception ignored) {}
                } else if (name.startsWith("META-INF/jars/") && name.endsWith(".jar")) {
                    collectModIdsRecursive(zis.readAllBytes(), out);
                }
            }
        } catch (Exception ignored) {}
    }

    private static void scanModJar(
            byte[] jarBytes,
            String modSlug,
            boolean isRenderMod,
            Set<String> fapiSubIds,
            Set<String> modifiedMethods,
            Set<String> activeConflicts,
            Map<String, ClassNode> vanillaInter,
            Map<String, ClassNode> forgeInter,
            List<StaticFinding> out,
            Set<String> seenKeys,
            int[] stats
    ) {
        Map<String, byte[]> entries = new HashMap<>();
        try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(jarBytes))) {
            ZipEntry ze;
            while ((ze = zis.getNextEntry()) != null) {
                if (!ze.isDirectory()) entries.put(ze.getName(), zis.readAllBytes());
            }
        } catch (Exception e) {
            return;
        }
        JsonObject fmj = null;
        String modId = null;
        if (entries.containsKey("fabric.mod.json")) {
            try {
                fmj = JsonParser.parseString(new String(entries.get("fabric.mod.json"), StandardCharsets.UTF_8)).getAsJsonObject();
                if (fmj.has("id")) modId = fmj.get("id").getAsString();
            } catch (Exception ignored) {}
        }
        if (modId != null && fapiSubIds.contains(modId)) return;
        stats[0]++;

        if (fmj != null && fmj.has("mixins") && fmj.get("mixins").isJsonArray()) {
            for (JsonElement el : fmj.getAsJsonArray("mixins")) {
                String cfgName = null;
                if (el.isJsonPrimitive()) cfgName = el.getAsString();
                else if (el.isJsonObject() && el.getAsJsonObject().has("config")) {
                    cfgName = el.getAsJsonObject().get("config").getAsString();
                }
                if (cfgName == null || !entries.containsKey(cfgName)) continue;
                parseMixinConfig(
                        entries, cfgName, modSlug, isRenderMod,
                        modifiedMethods, activeConflicts, vanillaInter, forgeInter, out, seenKeys, stats
                );
            }
        }
        for (Map.Entry<String, byte[]> e : entries.entrySet()) {
            if (e.getKey().startsWith("META-INF/jars/") && e.getKey().endsWith(".jar")) {
                scanModJar(
                        e.getValue(), modSlug, isRenderMod, fapiSubIds,
                        modifiedMethods, activeConflicts, vanillaInter, forgeInter, out, seenKeys, stats
                );
            }
        }
    }

    private static void parseMixinConfig(
            Map<String, byte[]> entries,
            String cfgName,
            String modSlug,
            boolean isRenderMod,
            Set<String> modifiedMethods,
            Set<String> activeConflicts,
            Map<String, ClassNode> vanillaInter,
            Map<String, ClassNode> forgeInter,
            List<StaticFinding> out,
            Set<String> seenKeys,
            int[] stats
    ) {
        JsonObject cfg;
        try {
            cfg = JsonParser.parseString(new String(entries.get(cfgName), StandardCharsets.UTF_8)).getAsJsonObject();
        } catch (Exception e) {
            return;
        }
        String pkg = cfg.has("package") ? cfg.get("package").getAsString().replace('.', '/') : "";
        Refmap refmap = new Refmap();
        if (cfg.has("refmap") && cfg.get("refmap").isJsonPrimitive()) {
            String rm = cfg.get("refmap").getAsString();
            if (entries.containsKey(rm)) {
                refmap = Refmap.parse(new String(entries.get(rm), StandardCharsets.UTF_8));
            }
        }
        List<String> relNames = new ArrayList<>();
        for (String sec : new String[]{"mixins", "client", "server"}) {
            if (cfg.has(sec) && cfg.get(sec).isJsonArray()) {
                for (JsonElement el : cfg.getAsJsonArray(sec)) {
                    if (el.isJsonPrimitive()) relNames.add(el.getAsString());
                }
            }
        }
        for (String rel : relNames) {
            String clsInternal = (pkg.isEmpty() ? "" : pkg + "/") + rel.replace('.', '/');
            byte[] clsBytes = entries.get(clsInternal + ".class");
            if (clsBytes == null) continue;
            stats[1]++;
            analyzeMixinClass(
                    clsBytes, cfgName, clsInternal, refmap, modSlug, isRenderMod,
                    modifiedMethods, activeConflicts, vanillaInter, forgeInter, out, seenKeys, stats
            );
        }
    }

    private static void analyzeMixinClass(
            byte[] clsBytes,
            String cfgName,
            String mixinClass,
            Refmap refmap,
            String modSlug,
            boolean isRenderMod,
            Set<String> modifiedMethods,
            Set<String> activeConflicts,
            Map<String, ClassNode> vanillaInter,
            Map<String, ClassNode> forgeInter,
            List<StaticFinding> out,
            Set<String> seenKeys,
            int[] stats
    ) {
        ClassNode cn = new ClassNode();
        new ClassReader(clsBytes).accept(cn, 0);
        AnnotationNode mixinAnn = findAnnotation(cn.visibleAnnotations, cn.invisibleAnnotations, "Lorg/spongepowered/asm/mixin/Mixin;");
        if (mixinAnn == null) return;

        Boolean clsRemapObj = (Boolean) getAnnValue(mixinAnn, "remap");
        boolean defaultRemap = clsRemapObj == null || clsRemapObj;

        List<String> targetClasses = new ArrayList<>();
        Object valObj = getAnnValue(mixinAnn, "value");
        if (valObj instanceof List<?> list) {
            for (Object o : list) {
                if (o instanceof Type t) targetClasses.add(t.getInternalName());
            }
        }
        Object tgtObj = getAnnValue(mixinAnn, "targets");
        if (tgtObj instanceof List<?> list) {
            for (Object o : list) {
                String raw = String.valueOf(o).replace('.', '/');
                String mapped = defaultRemap ? refmap.remap(mixinClass, raw) : raw;
                if (mapped.startsWith("L") && mapped.endsWith(";")) mapped = mapped.substring(1, mapped.length() - 1);
                targetClasses.add(mapped.replace('.', '/'));
            }
        }
        if (targetClasses.isEmpty()) return;

        for (MethodNode mn : cn.methods) {
            List<AnnotationNode> allAnns = new ArrayList<>();
            if (mn.visibleAnnotations != null) allAnns.addAll(mn.visibleAnnotations);
            if (mn.invisibleAnnotations != null) allAnns.addAll(mn.invisibleAnnotations);

            for (AnnotationNode an : allAnns) {
                String annType = MIXIN_ANNS.get(an.desc);
                if (annType == null) continue;
                stats[2]++;

                Boolean mRemapObj = (Boolean) getAnnValue(an, "remap");
                boolean mRemap = mRemapObj != null ? mRemapObj : defaultRemap;

                List<String> rawMethods = new ArrayList<>();
                if ("@Overwrite".equals(annType)) {
                    String mappedName = mRemap ? refmap.remap(mixinClass, mn.name + mn.desc) : (mn.name + mn.desc);
                    if (mappedName.equals(mn.name + mn.desc) && mRemap) {
                        String onlyName = refmap.remap(mixinClass, mn.name);
                        if (!onlyName.equals(mn.name)) mappedName = onlyName;
                    }
                    rawMethods.add(mappedName);
                } else {
                    Object mObj = getAnnValue(an, "method");
                    if (mObj instanceof List<?> list) {
                        for (Object o : list) {
                            String raw = String.valueOf(o);
                            rawMethods.add(mRemap ? refmap.remap(mixinClass, raw) : raw);
                        }
                    } else if (mObj instanceof String s) {
                        rawMethods.add(mRemap ? refmap.remap(mixinClass, s) : s);
                    }
                }

                for (String targetClass : targetClasses) {
                    ClassNode vcn = vanillaInter.get(targetClass);
                    ClassNode fcn = forgeInter.get(targetClass);
                    if (vcn == null || fcn == null) continue;

                    for (String sel : rawMethods) {
                        boolean isWildcard = "*".equals(sel) || (sel != null && sel.endsWith("*"));
                        Integer reqVal = (Integer) getAnnValue(an, "require");
                        boolean isOptional = (reqVal != null && reqVal == 0) || isWildcard || rawMethods.size() > 1;
                        List<MethodNode> matchedVanilla = resolveTargetMethods(vcn, sel, "@Overwrite".equals(annType) ? mn.desc : null);
                        for (MethodNode vmn : matchedVanilla) {
                            String sig = vmn.name + vmn.desc;
                            String mKey = targetClass + "#" + sig;
                            boolean inConflict = activeConflicts.contains(mKey);
                            if (!modifiedMethods.contains(mKey) && !inConflict) continue;

                            String dedupKey = modSlug + "|" + mixinClass + "#" + mn.name + mn.desc + "|" + annType + "|" + mKey;
                            if (!seenKeys.add(dedupKey)) continue;

                            MethodNode fmn = findMethod(fcn, vmn.name, vmn.desc);
                            String[] verdict;
                            if (fmn == null) {
                                verdict = new String[]{V_BROKEN, "METHOD_REMOVED_OR_RENAMED", "Method signature removed/changed in Forge"};
                            } else {
                                verdict = evaluateInjection(targetClass, vmn, fmn, annType, an, mn, refmap, mixinClass, mRemap);
                            }
                            if (isOptional && V_UNKNOWN.equals(verdict[0]) && verdict[2] != null
                                    && (verdict[2].startsWith("Target not matched in vanilla") || verdict[2].startsWith("Slice not matched in vanilla"))) {
                                continue;
                            }

                            out.add(new StaticFinding(
                                    modSlug,
                                    isRenderMod,
                                    cfgName,
                                    mixinClass,
                                    mn.name,
                                    mn.desc,
                                    annType,
                                    targetClass,
                                    sig,
                                    mKey,
                                    inConflict,
                                    formatInjectionPoint(an, annType, refmap, mixinClass, mRemap),
                                    verdict[0],
                                    verdict[1],
                                    verdict[2]
                            ));
                        }
                    }
                }
            }
        }
    }

    // Returns [verdict, failureCategory, detail]
    private static String[] evaluateInjection(
            String interOwner,
            MethodNode vanillaMn,
            MethodNode forgeMn,
            String annType,
            AnnotationNode ann,
            MethodNode handlerMn,
            Refmap refmap,
            String mixinClass,
            boolean defaultRemap
    ) {
        if ("@Overwrite".equals(annType)) {
            return new String[]{V_OVERWRITE, "OVERWRITE", "Method overwritten by mixin"};
        }
        if ("@WrapMethod".equals(annType)) {
            return new String[]{V_UNAFFECTED, "NONE", "Wraps entire method signature (unchanged)"};
        }

        Boolean annRemap = (Boolean) getAnnValue(ann, "remap");
        boolean remap = annRemap != null ? annRemap : defaultRemap;

        Map<String, SliceSpec> slices = new HashMap<>();
        Object sliceObj = getAnnValue(ann, "slice");
        if (sliceObj instanceof AnnotationNode san) {
            SliceSpec sp = parseSlice(san, refmap, mixinClass, remap);
            slices.put(sp.id, sp);
        } else if (sliceObj instanceof List<?> list) {
            for (Object o : list) {
                if (o instanceof AnnotationNode san) {
                    SliceSpec sp = parseSlice(san, refmap, mixinClass, remap);
                    slices.put(sp.id, sp);
                }
            }
        }

        List<AnnotationNode> localParamAnns = new ArrayList<>();
        List<Type> localParamTypes = new ArrayList<>();
        Type[] handlerArgs = Type.getArgumentTypes(handlerMn.desc);
        if (handlerMn.visibleParameterAnnotations != null || handlerMn.invisibleParameterAnnotations != null) {
            for (int p = 0; p < handlerArgs.length; p++) {
                List<AnnotationNode> pAnns = new ArrayList<>();
                if (handlerMn.visibleParameterAnnotations != null && p < handlerMn.visibleParameterAnnotations.length && handlerMn.visibleParameterAnnotations[p] != null)
                    pAnns.addAll(handlerMn.visibleParameterAnnotations[p]);
                if (handlerMn.invisibleParameterAnnotations != null && p < handlerMn.invisibleParameterAnnotations.length && handlerMn.invisibleParameterAnnotations[p] != null)
                    pAnns.addAll(handlerMn.invisibleParameterAnnotations[p]);
                for (AnnotationNode pa : pAnns) {
                    if (pa.desc.endsWith("/Local;")) {
                        localParamAnns.add(pa);
                        localParamTypes.add(handlerArgs[p]);
                    }
                }
            }
        }

        boolean capturesLocals = false;
        String localsMode = "NO_CAPTURE";
        if ("@Inject".equals(annType)) {
            Object locObj = getAnnValue(ann, "locals");
            if (locObj instanceof String[] arr && arr.length == 2) {
                localsMode = arr[1];
                if (!"NO_CAPTURE".equals(localsMode)) capturesLocals = true;
            }
        }

        if ("@ModifyConstant".equals(annType)) {
            List<ConstantSpec> cspecs = new ArrayList<>();
            Object cObj = getAnnValue(ann, "constant");
            if (cObj instanceof AnnotationNode can) cspecs.add(parseConstant(can, refmap, mixinClass, remap));
            else if (cObj instanceof List<?> list) {
                for (Object o : list) if (o instanceof AnnotationNode can) cspecs.add(parseConstant(can, refmap, mixinClass, remap));
            }
            if (cspecs.isEmpty()) return new String[]{V_UNKNOWN, "UNKNOWN", "No @Constant specified"};
            for (ConstantSpec cs : cspecs) {
                SliceSpec sp = slices.get(cs.sliceId);
                int[] vr = resolveSliceRange(vanillaMn, sp);
                int[] fr = resolveSliceRange(forgeMn, sp);
                if (vr == null || fr == null) return new String[]{V_UNKNOWN, "UNKNOWN", "Unparseable slice"};
                if (fr[0] < 0) return new String[]{V_BROKEN, "SLICE_DISAPPEARED", "Slice boundary disappeared in Forge"};
                if (vr[0] < 0) return new String[]{V_UNKNOWN, "UNKNOWN", "Slice not matched in vanilla"};
                List<Integer> vm = findConstantMatches(vanillaMn, cs, vr[0], vr[1]);
                List<Integer> fm = findConstantMatches(forgeMn, cs, fr[0], fr[1]);
                if (vm == null || fm == null) return new String[]{V_UNKNOWN, "UNKNOWN", "Constant spec unparseable"};
                if (vm.isEmpty()) return new String[]{V_UNKNOWN, "UNKNOWN", "Constant not found in vanilla"};
                if (fm.isEmpty()) return new String[]{V_BROKEN, "TARGET_DISAPPEARED", "Constant disappeared in Forge"};
                if (cs.ordinal >= 0 && cs.ordinal >= fm.size()) return new String[]{V_BROKEN, "ORDINAL_OUT_OF_RANGE", "Constant ordinal out of range in Forge"};
                if (cs.ordinal < 0 && vm.size() != fm.size()) return new String[]{V_POSITION_SHIFTED, "MATCH_COUNT_CHANGED", "Constant match count changed: " + vm.size() + "->" + fm.size()};
                if (cs.ordinal >= 0 && vm.size() != fm.size()) return new String[]{V_POSITION_SHIFTED, "ORDINAL_SHIFT_RISK", "Constant count changed (" + vm.size() + "->" + fm.size() + ") with ordinal=" + cs.ordinal};
            }
            return new String[]{V_UNAFFECTED, "NONE", "Constant target preserved"};
        }

        List<AtSpec> ats = new ArrayList<>();
        Object atObj = getAnnValue(ann, "at");
        if (atObj instanceof AnnotationNode aan) ats.add(parseAt(aan, refmap, mixinClass, remap));
        else if (atObj instanceof List<?> list) {
            for (Object o : list) if (o instanceof AnnotationNode aan) ats.add(parseAt(aan, refmap, mixinClass, remap));
        }

        if ("@ModifyReturnValue".equals(annType) && ats.isEmpty()) {
            AtSpec retAt = new AtSpec();
            retAt.value = "RETURN";
            ats.add(retAt);
        }
        if ("@WrapOperation".equals(annType) && ats.isEmpty() && getAnnValue(ann, "constant") != null) {
            return evaluateInjection(interOwner, vanillaMn, forgeMn, "@ModifyConstant", ann, handlerMn, refmap, mixinClass, defaultRemap);
        }
        if (ats.isEmpty()) {
            return new String[]{V_UNKNOWN, "UNKNOWN", "No @At specified"};
        }

        Frame<BasicValue>[] vFrames = null;
        Frame<BasicValue>[] fFrames = null;
        boolean needFrames = capturesLocals || "@ModifyVariable".equals(annType) || !localParamAnns.isEmpty();

        List<String> notes = new ArrayList<>();
        for (AtSpec at : ats) {
            SliceSpec sp = slices.get(at.sliceId);
            int[] vr = resolveSliceRange(vanillaMn, sp);
            int[] fr = resolveSliceRange(forgeMn, sp);
            if (vr == null || fr == null) return new String[]{V_UNKNOWN, "UNKNOWN", "Unparseable slice"};
            if (vr[0] < 0) return new String[]{V_UNKNOWN, "UNKNOWN", "Slice not matched in vanilla"};
            if (fr[0] < 0) return new String[]{V_BROKEN, "SLICE_DISAPPEARED", "Slice boundary disappeared in Forge"};

            List<Integer> vm = findAtMatches(vanillaMn, at, vr[0], vr[1]);
            List<Integer> fm = findAtMatches(forgeMn, at, fr[0], fr[1]);
            if (vm == null || fm == null) {
                return new String[]{V_UNKNOWN, "UNKNOWN", "Unsupported/unparseable @At(" + at.value + ")"};
            }
            if (vm.isEmpty()) {
                return new String[]{V_UNKNOWN, "UNKNOWN", "Target not matched in vanilla: " + at.value + " " + at.target};
            }
            if (fm.isEmpty()) {
                return new String[]{V_BROKEN, "TARGET_DISAPPEARED", "Target disappeared in Forge: " + at.value + " " + at.target};
            }

            List<Integer> vPicked = new ArrayList<>();
            List<Integer> fPicked = new ArrayList<>();
            if (at.ordinal >= 0) {
                if (at.ordinal >= vm.size()) return new String[]{V_UNKNOWN, "UNKNOWN", "Ordinal " + at.ordinal + " >= vanilla matches " + vm.size()};
                if (at.ordinal >= fm.size()) return new String[]{V_BROKEN, "ORDINAL_OUT_OF_RANGE", "Ordinal " + at.ordinal + " >= Forge matches " + fm.size()};
                if ("RETURN".equals(at.value) && vm.size() != fm.size()) {
                    return new String[]{V_POSITION_SHIFTED, "RETURN_COUNT_CHANGED", "RETURN count changed (" + vm.size() + "->" + fm.size() + ") with ordinal=" + at.ordinal};
                }
                if (!"HEAD".equals(at.value) && !"TAIL".equals(at.value) && vm.size() != fm.size()) {
                    // Check if the surrounding context at ordinal changed
                    if (!sameContextAnchor(vanillaMn, vm.get(at.ordinal), forgeMn, fm.get(at.ordinal))) {
                        return new String[]{V_POSITION_SHIFTED, "ORDINAL_SHIFTED", "Match count changed (" + vm.size() + "->" + fm.size() + ") and ordinal=" + at.ordinal + " context shifted for " + at.value + " " + at.target};
                    }
                }
                vPicked.add(vm.get(at.ordinal));
                fPicked.add(fm.get(at.ordinal));
            } else {
                if ("RETURN".equals(at.value) && vm.size() != fm.size()) {
                    return new String[]{V_POSITION_SHIFTED, "RETURN_COUNT_CHANGED", "RETURN count changed (" + vm.size() + "->" + fm.size() + ")"};
                }
                if (!"HEAD".equals(at.value) && !"TAIL".equals(at.value) && !"RETURN".equals(at.value)) {
                    if (vm.size() != fm.size()) {
                        return new String[]{V_POSITION_SHIFTED, "MATCH_COUNT_CHANGED", "Match count changed in Forge: " + vm.size() + "->" + fm.size() + " for " + at.value + " " + at.target};
                    }
                    vPicked.addAll(vm);
                    fPicked.addAll(fm);
                } else {
                    vPicked.add(vm.get(0));
                    fPicked.add(fm.get(0));
                }
            }

            if (needFrames) {
                if (vFrames == null) vFrames = analyzeFrames(interOwner, vanillaMn);
                if (fFrames == null) fFrames = analyzeFrames(interOwner, forgeMn);
                if (vFrames == null || fFrames == null) {
                    return new String[]{V_UNKNOWN, "UNKNOWN", "ASM frame analysis failed"};
                }
                int firstLocal = firstNonParamSlot(vanillaMn);
                for (int k = 0; k < Math.min(vPicked.size(), fPicked.size()); k++) {
                    int vi = vPicked.get(k);
                    int fi = fPicked.get(k);
                    // For STORE or shift=AFTER, the stored value is only live in the LVT at the next instruction.
                    // For INVOKE_ASSIGN, the value is only live in the LVT after the immediate *STORE following INVOKE.
                    if ("INVOKE_ASSIGN".equals(at.value)) {
                        vi = nextFrameAfterInvokeAssign(vanillaMn, vFrames, vi);
                        fi = nextFrameAfterInvokeAssign(forgeMn, fFrames, fi);
                    } else if ("STORE".equals(at.value) || "AFTER".equals(at.shift)) {
                        vi = nextFrameIndex(vFrames, vi);
                        fi = nextFrameIndex(fFrames, fi);
                    }
                    List<String> vLocs = getLocalTypesAt(vFrames, vi, firstLocal);
                    List<String> fLocs = getLocalTypesAt(fFrames, fi, firstLocal);
                    if (vLocs == null || fLocs == null) return new String[]{V_UNKNOWN, "UNKNOWN", "Unreachable frame at injection point"};

                    if (capturesLocals) {
                        int ciIdx = -1;
                        for (int p = 0; p < handlerArgs.length; p++) {
                            if (handlerArgs[p].getDescriptor().contains("CallbackInfo")) { ciIdx = p; break; }
                        }
                        int capturedCount = ciIdx >= 0 ? (handlerArgs.length - ciIdx - 1) : 0;
                        int effectiveCaptured = Math.max(0, capturedCount - localParamAnns.size());
                        if (effectiveCaptured > 0) {
                            List<String> vPrefix = nonTopPrefix(vLocs, effectiveCaptured);
                            List<String> fPrefix = nonTopPrefix(fLocs, effectiveCaptured);
                            if (!vPrefix.equals(fPrefix)) {
                                return new String[]{V_BROKEN, "LOCAL_CAPTURE_CHANGED", "LocalCapture LVT changed (" + localsMode + "): vanilla=" + vPrefix + " forge=" + fPrefix};
                            }
                        } else if (!vLocs.equals(fLocs)) {
                            return new String[]{V_BROKEN, "LOCAL_CAPTURE_CHANGED", "LocalCapture LVT changed (" + localsMode + "): vanilla=" + vLocs + " forge=" + fLocs};
                        }
                    }

                    if ("@ModifyVariable".equals(annType)) {
                        Boolean argsOnly = (Boolean) getAnnValue(ann, "argsOnly");
                        if (!Boolean.TRUE.equals(argsOnly)) {
                            Object nameObj = getAnnValue(ann, "name");
                            if (nameObj != null) {
                                return new String[]{V_UNKNOWN, "UNKNOWN", "@ModifyVariable uses LVT name=" + nameObj};
                            }
                            String targetDesc = Type.getReturnType(handlerMn.desc).getDescriptor();
                            Integer varIndex = (Integer) getAnnValue(ann, "index");
                            Integer varOrdinal = (Integer) getAnnValue(ann, "ordinal");
                            if (varIndex != null && varIndex >= 0) {
                                String vt = slotType(vFrames[vi], varIndex);
                                String ft = slotType(fFrames[fi], varIndex);
                                if (!Objects.equals(vt, ft)) {
                                    return new String[]{V_BROKEN, "LOCAL_VAR_CHANGED", "@ModifyVariable index=" + varIndex + " type changed: " + vt + "->" + ft};
                                }
                            } else {
                                int vCnt = countMatchingSlots(vFrames[vi], targetDesc);
                                int fCnt = countMatchingSlots(fFrames[fi], targetDesc);
                                if (vCnt != fCnt) {
                                    return new String[]{V_BROKEN, "LOCAL_VAR_CHANGED", "@ModifyVariable local count for " + targetDesc + " changed: " + vCnt + "->" + fCnt};
                                }
                                if (varOrdinal != null && varOrdinal >= 0 && varOrdinal >= fCnt) {
                                    return new String[]{V_BROKEN, "LOCAL_VAR_CHANGED", "@ModifyVariable ordinal=" + varOrdinal + " out of range (" + fCnt + ")"};
                                }
                            }
                        }
                    }

                    for (int li = 0; li < localParamAnns.size(); li++) {
                        AnnotationNode lann = localParamAnns.get(li);
                        Boolean argsOnly = (Boolean) getAnnValue(lann, "argsOnly");
                        if (Boolean.TRUE.equals(argsOnly)) continue;
                        String ldesc = localParamTypes.get(li).getDescriptor();
                        if (ldesc.contains("mixinextras/sugar/ref/")) {
                            if (!vLocs.equals(fLocs)) {
                                return new String[]{V_BROKEN, "LOCAL_VAR_CHANGED", "MixinExtras @Local ref LVT changed"};
                            }
                        } else {
                            Integer lIndex = (Integer) getAnnValue(lann, "index");
                            if (lIndex != null && lIndex >= 0) {
                                if (!Objects.equals(slotType(vFrames[vi], lIndex), slotType(fFrames[fi], lIndex))) {
                                    return new String[]{V_BROKEN, "LOCAL_VAR_CHANGED", "@Local index=" + lIndex + " slot changed"};
                                }
                            } else {
                                Integer lOrd = (Integer) getAnnValue(lann, "ordinal");
                                int vCnt = countMatchingSlots(vFrames[vi], ldesc);
                                int fCnt = countMatchingSlots(fFrames[fi], ldesc);
                                if (lOrd != null && lOrd >= 0) {
                                    if (lOrd >= fCnt) {
                                        return new String[]{V_BROKEN, "LOCAL_VAR_CHANGED", "@Local ordinal=" + lOrd + " out of range (" + fCnt + ") for " + ldesc};
                                    }
                                    if (vCnt != fCnt) {
                                        int vSlot = nthMatchingSlot(vFrames[vi], ldesc, lOrd);
                                        int fSlot = nthMatchingSlot(fFrames[fi], ldesc, lOrd);
                                        if (!(vSlot >= 0 && vSlot == fSlot && vSlot < firstLocal)) {
                                            return new String[]{V_POSITION_SHIFTED, "LOCAL_VAR_CHANGED", "@Local ordinal=" + lOrd + " count for " + ldesc + " changed: " + vCnt + "->" + fCnt + " (slot " + vSlot + "->" + fSlot + ")"};
                                        }
                                    }
                                } else if (vCnt != fCnt && fCnt != 1) {
                                    return new String[]{V_BROKEN, "LOCAL_VAR_CHANGED", "@Local count for " + ldesc + " changed: " + vCnt + "->" + fCnt};
                                }
                            }
                        }
                    }
                }
            }
            notes.add(at.value + (at.target != null ? " " + at.target : ""));
        }

        return new String[]{V_UNAFFECTED, "NONE", "OK: " + String.join("; ", notes)};
    }

    private static int nextFrameIndex(Frame<BasicValue>[] frames, int idx) {
        for (int i = idx + 1; i < frames.length; i++) {
            if (frames[i] != null) return i;
        }
        return idx;
    }

    private static int nextFrameAfterInvokeAssign(MethodNode mn, Frame<BasicValue>[] frames, int idx) {
        int realSteps = 0;
        for (int i = idx + 1; i < mn.instructions.size() && realSteps < 8; i++) {
            int op = mn.instructions.get(i).getOpcode();
            if (op < 0) continue;
            realSteps++;
            if (op >= Opcodes.ISTORE && op <= Opcodes.ASTORE) {
                return nextFrameIndex(frames, i);
            }
            if (op == Opcodes.RETURN || (op >= Opcodes.IRETURN && op <= Opcodes.ARETURN) || op == Opcodes.ATHROW) {
                break;
            }
        }
        return nextFrameIndex(frames, idx);
    }

    private static int nthMatchingSlot(Frame<BasicValue> f, String targetDesc, int ordinal) {
        int count = 0;
        for (int s = 0; s < f.getLocals(); s++) {
            BasicValue v = f.getLocal(s);
            if (v == null || v == BasicValue.UNINITIALIZED_VALUE) continue;
            Type t = v.getType();
            if (t != null) {
                String d = t.getDescriptor();
                boolean match = d.equals(targetDesc)
                        || ("I".equals(d) && ("Z".equals(targetDesc) || "B".equals(targetDesc) || "C".equals(targetDesc) || "S".equals(targetDesc)));
                if (match) {
                    if (count == ordinal) return s;
                    count++;
                }
                if (v.getSize() == 2) s++;
            }
        }
        return -1;
    }

    private static boolean sameContextAnchor(MethodNode vmn, int vi, MethodNode fmn, int fi) {
        String vPrev = nearestMemberAnchor(vmn, vi, -1);
        String fPrev = nearestMemberAnchor(fmn, fi, -1);
        String vNext = nearestMemberAnchor(vmn, vi, 1);
        String fNext = nearestMemberAnchor(fmn, fi, 1);
        return Objects.equals(vPrev, fPrev) && Objects.equals(vNext, fNext);
    }

    private static String nearestMemberAnchor(MethodNode mn, int idx, int dir) {
        int steps = 0;
        for (int i = idx + dir; i >= 0 && i < mn.instructions.size() && steps < 25; i += dir) {
            AbstractInsnNode insn = mn.instructions.get(i);
            if (insn.getOpcode() < 0) continue;
            steps++;
            if (insn instanceof MethodInsnNode mi) return "M:" + mi.owner + "#" + mi.name + mi.desc;
            if (insn instanceof FieldInsnNode fi) return "F:" + fi.owner + "." + fi.name + ":" + fi.desc;
        }
        return "";
    }

    // ---- Helper methods ported faithfully from PilotAnalyzer ----

    private static Map<String, byte[]> loadSrgBytes(Path... jars) throws IOException {
        Map<String, byte[]> map = new HashMap<>();
        for (Path jar : jars) {
            if (jar == null || !Files.exists(jar)) continue;
            try (ZipFile zf = new ZipFile(jar.toFile())) {
                Enumeration<? extends ZipEntry> en = zf.entries();
                while (en.hasMoreElements()) {
                    ZipEntry ze = en.nextElement();
                    if (!ze.getName().endsWith(".class")) continue;
                    String internal = ze.getName().substring(0, ze.getName().length() - 6);
                    if (!map.containsKey(internal)) {
                        try (InputStream is = zf.getInputStream(ze)) {
                            map.put(internal, is.readAllBytes());
                        }
                    }
                }
            }
        }
        return map;
    }

    private static void loadInterHierarchy(Path jar, Remapper remapper, Map<String, List<String>> out) throws IOException {
        if (jar == null || !Files.exists(jar)) return;
        try (ZipFile zf = new ZipFile(jar.toFile())) {
            Enumeration<? extends ZipEntry> en = zf.entries();
            while (en.hasMoreElements()) {
                ZipEntry ze = en.nextElement();
                if (!ze.getName().endsWith(".class")) continue;
                try (InputStream is = zf.getInputStream(ze)) {
                    ClassReader cr = new ClassReader(is);
                    String inter = remapper.map(cr.getClassName());
                    List<String> ps = out.computeIfAbsent(inter, k -> new ArrayList<>());
                    if (cr.getSuperName() != null) {
                        String sup = remapper.map(cr.getSuperName());
                        if (!ps.contains(sup)) ps.add(sup);
                    }
                    if (cr.getInterfaces() != null) {
                        for (String itf : cr.getInterfaces()) {
                            String mi = remapper.map(itf);
                            if (!ps.contains(mi)) ps.add(mi);
                        }
                    }
                }
            }
        }
    }

    private static ClassNode remapToInter(byte[] srgBytes, Remapper remapper) {
        ClassNode cn = new ClassNode();
        new ClassReader(srgBytes).accept(new ClassRemapper(cn, remapper), 0);
        return cn;
    }

    private static boolean insnsEqual(MethodNode a, MethodNode b) {
        List<AbstractInsnNode> al = realInsns(a.instructions);
        List<AbstractInsnNode> bl = realInsns(b.instructions);
        if (al.size() != bl.size()) return false;
        for (int i = 0; i < al.size(); i++) {
            AbstractInsnNode ia = al.get(i), ib = bl.get(i);
            if (ia.getOpcode() != ib.getOpcode() || ia.getType() != ib.getType()) return false;
            if (ia instanceof MethodInsnNode ma && ib instanceof MethodInsnNode mb) {
                if (!ma.owner.equals(mb.owner) || !ma.name.equals(mb.name) || !ma.desc.equals(mb.desc) || ma.itf != mb.itf) return false;
            } else if (ia instanceof FieldInsnNode fa && ib instanceof FieldInsnNode fb) {
                if (!fa.owner.equals(fb.owner) || !fa.name.equals(fb.name) || !fa.desc.equals(fb.desc)) return false;
            } else if (ia instanceof TypeInsnNode ta && ib instanceof TypeInsnNode tb) {
                if (!ta.desc.equals(tb.desc)) return false;
            } else if (ia instanceof LdcInsnNode la && ib instanceof LdcInsnNode lb) {
                if (!Objects.equals(la.cst, lb.cst)) return false;
            }
        }
        return true;
    }

    private static List<AbstractInsnNode> realInsns(InsnList list) {
        List<AbstractInsnNode> out = new ArrayList<>();
        if (list == null) return out;
        for (AbstractInsnNode n = list.getFirst(); n != null; n = n.getNext()) {
            if (n.getOpcode() >= 0) out.add(n);
        }
        return out;
    }

    private static Object getAnnValue(AnnotationNode an, String key) {
        if (an == null || an.values == null) return null;
        for (int i = 0; i < an.values.size(); i += 2) {
            if (key.equals(an.values.get(i))) return an.values.get(i + 1);
        }
        return null;
    }

    private static AnnotationNode findAnnotation(List<AnnotationNode> vis, List<AnnotationNode> invis, String desc) {
        if (vis != null) for (AnnotationNode a : vis) if (desc.equals(a.desc)) return a;
        if (invis != null) for (AnnotationNode a : invis) if (desc.equals(a.desc)) return a;
        return null;
    }

    private static AtSpec parseAt(AnnotationNode an, Refmap refmap, String mixinClass, boolean remap) {
        AtSpec spec = new AtSpec();
        spec.value = (String) getAnnValue(an, "value");
        String rawTarget = (String) getAnnValue(an, "target");
        Boolean atRemap = (Boolean) getAnnValue(an, "remap");
        boolean doRemap = atRemap != null ? atRemap : remap;
        if (rawTarget != null) spec.target = doRemap ? refmap.remap(mixinClass, rawTarget) : rawTarget;
        Integer ord = (Integer) getAnnValue(an, "ordinal");
        if (ord != null) spec.ordinal = ord;
        Integer opc = (Integer) getAnnValue(an, "opcode");
        if (opc != null) spec.opcode = opc;
        String[] sh = (String[]) getAnnValue(an, "shift");
        if (sh != null && sh.length == 2) spec.shift = sh[1];
        Object argsObj = getAnnValue(an, "args");
        if (argsObj instanceof List<?> list) {
            for (Object o : list) {
                String s = String.valueOf(o);
                if (doRemap && s.startsWith("class=")) spec.args.add("class=" + refmap.remap(mixinClass, s.substring(6)));
                else spec.args.add(s);
            }
        }
        String sid = (String) getAnnValue(an, "slice");
        if (sid != null) spec.sliceId = sid;
        return spec;
    }

    private static SliceSpec parseSlice(AnnotationNode an, Refmap refmap, String mixinClass, boolean remap) {
        SliceSpec sp = new SliceSpec();
        String id = (String) getAnnValue(an, "id");
        if (id != null) sp.id = id;
        AnnotationNode from = (AnnotationNode) getAnnValue(an, "from");
        if (from != null) sp.from = parseAt(from, refmap, mixinClass, remap);
        AnnotationNode to = (AnnotationNode) getAnnValue(an, "to");
        if (to != null) sp.to = parseAt(to, refmap, mixinClass, remap);
        return sp;
    }

    private static ConstantSpec parseConstant(AnnotationNode an, Refmap refmap, String mixinClass, boolean remap) {
        ConstantSpec cs = new ConstantSpec();
        Object iv = getAnnValue(an, "intValue");
        if (iv instanceof Integer i) { cs.hasInt = true; cs.intVal = i; }
        Object fv = getAnnValue(an, "floatValue");
        if (fv instanceof Float f) { cs.hasFloat = true; cs.floatVal = f; }
        Object lv = getAnnValue(an, "longValue");
        if (lv instanceof Long l) { cs.hasLong = true; cs.longVal = l; }
        Object dv = getAnnValue(an, "doubleValue");
        if (dv instanceof Double d) { cs.hasDouble = true; cs.doubleVal = d; }
        Object sv = getAnnValue(an, "stringValue");
        if (sv instanceof String s) { cs.hasString = true; cs.stringVal = s; }
        Object cv = getAnnValue(an, "classValue");
        if (cv instanceof Type t) { cs.hasClass = true; cs.classVal = t.getInternalName(); }
        Object nv = getAnnValue(an, "nullValue");
        if (nv instanceof Boolean b && b) { cs.hasNull = true; }
        Integer ord = (Integer) getAnnValue(an, "ordinal");
        if (ord != null) cs.ordinal = ord;
        Object ezc = getAnnValue(an, "expandZeroConditions");
        if (ezc instanceof List<?> list) {
            for (Object o : list) if (o instanceof String[] arr && arr.length == 2) cs.expandZeroConditions.add(arr[1]);
        }
        String sid = (String) getAnnValue(an, "slice");
        if (sid != null) cs.sliceId = sid;
        return cs;
    }

    private static TargetMember parseTargetSelector(String s) {
        if (s == null || s.isEmpty()) return null;
        s = s.trim().replaceAll("\\s*:\\s*", ":");
        // Strip Mixin regex/quantifier suffixes such as {,1}, {1,}, *, + on field/method names
        s = s.replaceAll("\\{\\d*,?\\d*\\}(?=:|\\(|$)", "");
        s = s.replaceAll("[*+](?=:|\\(|$)", "");
        TargetMember tm = new TargetMember();
        if (s.startsWith("L") && s.contains(";")) {
            int semi = s.indexOf(';');
            tm.owner = s.substring(1, semi).replace('.', '/');
            String rest = s.substring(semi + 1);
            if (rest.isEmpty()) return tm;
            int paren = rest.indexOf('(');
            int colon = rest.indexOf(':');
            if (paren >= 0 && (colon < 0 || paren < colon)) {
                tm.name = rest.substring(0, paren);
                tm.desc = rest.substring(paren);
            } else if (colon >= 0) {
                tm.name = rest.substring(0, colon);
                tm.desc = rest.substring(colon + 1);
                tm.isField = true;
            } else {
                tm.name = rest;
            }
            return tm;
        }
        int paren = s.indexOf('(');
        int colon = s.indexOf(':');
        if (paren >= 0 && (colon < 0 || paren < colon)) {
            String left = s.substring(0, paren);
            tm.desc = s.substring(paren);
            int dot = left.lastIndexOf('.');
            if (dot >= 0) { tm.owner = left.substring(0, dot).replace('.', '/'); tm.name = left.substring(dot + 1); }
            else tm.name = left;
            return tm;
        }
        if (colon >= 0) {
            String left = s.substring(0, colon);
            tm.desc = s.substring(colon + 1);
            tm.isField = true;
            int dot = left.lastIndexOf('.');
            if (dot >= 0) { tm.owner = left.substring(0, dot).replace('.', '/'); tm.name = left.substring(dot + 1); }
            else tm.name = left;
            return tm;
        }
        tm.name = s;
        return tm;
    }

    private static List<Integer> findAtMatches(MethodNode mn, AtSpec at, int startIdx, int endIdx) {
        List<Integer> matches = new ArrayList<>();
        if (at == null || at.value == null) return matches;
        String kind = at.value;
        int n = mn.instructions.size();
        int lo = Math.max(0, startIdx);
        int hi = Math.min(n - 1, endIdx);

        if ("HEAD".equals(kind)) {
            for (int i = lo; i <= hi; i++) if (mn.instructions.get(i).getOpcode() >= 0) { matches.add(i); break; }
            return matches;
        }
        if ("TAIL".equals(kind)) {
            for (int i = hi; i >= lo; i--) {
                int op = mn.instructions.get(i).getOpcode();
                if (op >= Opcodes.IRETURN && op <= Opcodes.RETURN) { matches.add(i); break; }
            }
            return matches;
        }
        if ("RETURN".equals(kind)) {
            for (int i = lo; i <= hi; i++) {
                int op = mn.instructions.get(i).getOpcode();
                if (op >= Opcodes.IRETURN && op <= Opcodes.RETURN) matches.add(i);
            }
            return matches;
        }
        if ("INVOKE".equals(kind) || "INVOKE_ASSIGN".equals(kind) || "INVOKE_STRING".equals(kind)) {
            TargetMember tm = parseTargetSelector(at.target);
            if (tm == null || tm.name == null) return null;
            for (int i = lo; i <= hi; i++) {
                AbstractInsnNode insn = mn.instructions.get(i);
                if (insn instanceof MethodInsnNode min) {
                    if (tm.owner != null && !tm.owner.equals(min.owner)) continue;
                    if (!tm.name.equals(min.name)) continue;
                    if (tm.desc != null && !tm.desc.equals(min.desc)) continue;
                    if (at.opcode >= 0 && min.getOpcode() != at.opcode) continue;
                    matches.add(i);
                }
            }
            return matches;
        }
        if ("FIELD".equals(kind)) {
            TargetMember tm = parseTargetSelector(at.target);
            if (tm == null || tm.name == null) return null;
            for (int i = lo; i <= hi; i++) {
                AbstractInsnNode insn = mn.instructions.get(i);
                if (insn instanceof FieldInsnNode fin) {
                    if (tm.owner != null && !tm.owner.equals(fin.owner)) continue;
                    if (!tm.name.equals(fin.name)) continue;
                    if (tm.desc != null && !tm.desc.equals(fin.desc)) continue;
                    if (at.opcode >= 0 && fin.getOpcode() != at.opcode) continue;
                    matches.add(i);
                }
            }
            return matches;
        }
        if ("NEW".equals(kind)) {
            String targetClass = null;
            String ctorDesc = null;
            if (at.target != null && !at.target.isEmpty()) {
                String t = at.target.trim();
                int paren = t.indexOf('(');
                if (paren >= 0) {
                    ctorDesc = t.substring(paren);
                    int r = ctorDesc.indexOf(')');
                    if (r >= 0 && r + 1 < ctorDesc.length() && ctorDesc.charAt(r + 1) == 'L') {
                        String ret = ctorDesc.substring(r + 2);
                        if (ret.endsWith(";")) ret = ret.substring(0, ret.length() - 1);
                        targetClass = ret.replace('.', '/');
                        ctorDesc = ctorDesc.substring(0, r + 1) + "V";
                    } else {
                        TargetMember tm = parseTargetSelector(t);
                        if (tm != null) targetClass = tm.owner != null ? tm.owner : tm.name;
                    }
                } else {
                    if (t.startsWith("L") && t.endsWith(";")) t = t.substring(1, t.length() - 1);
                    targetClass = t.replace('.', '/');
                }
            }
            for (String a : at.args) {
                if (a.startsWith("class=")) {
                    String c = a.substring(6).replace('.', '/');
                    if (c.startsWith("L") && c.endsWith(";")) c = c.substring(1, c.length() - 1);
                    targetClass = c;
                }
            }
            if (targetClass == null) return null;
            for (int i = lo; i <= hi; i++) {
                AbstractInsnNode insn = mn.instructions.get(i);
                if (insn instanceof TypeInsnNode tin && tin.getOpcode() == Opcodes.NEW && targetClass.equals(tin.desc)) {
                    if (ctorDesc != null) {
                        boolean matchedCtor = false;
                        for (int j = i + 1; j <= Math.min(hi, i + 40); j++) {
                            AbstractInsnNode next = mn.instructions.get(j);
                            if (next instanceof MethodInsnNode min && min.getOpcode() == Opcodes.INVOKESPECIAL
                                    && min.owner.equals(targetClass) && min.name.equals("<init>") && min.desc.equals(ctorDesc)) {
                                matchedCtor = true;
                                break;
                            }
                        }
                        if (!matchedCtor) continue;
                    }
                    matches.add(i);
                }
            }
            return matches;
        }
        if ("CONSTANT".equals(kind)) {
            ConstantSpec cs = new ConstantSpec();
            for (String a : at.args) {
                int eq = a.indexOf('=');
                if (eq < 0) continue;
                String k = a.substring(0, eq).trim();
                String v = a.substring(eq + 1).trim();
                try {
                    switch (k) {
                        case "intValue" -> { cs.hasInt = true; cs.intVal = Integer.parseInt(v); }
                        case "floatValue" -> { cs.hasFloat = true; cs.floatVal = Float.parseFloat(v); }
                        case "longValue" -> { cs.hasLong = true; cs.longVal = Long.parseLong(v); }
                        case "doubleValue" -> { cs.hasDouble = true; cs.doubleVal = Double.parseDouble(v); }
                        case "stringValue" -> { cs.hasString = true; cs.stringVal = v; }
                        case "nullValue" -> { cs.hasNull = Boolean.parseBoolean(v); }
                        case "classValue" -> {
                            cs.hasClass = true;
                            String c = v.replace('.', '/');
                            if (c.startsWith("L") && c.endsWith(";")) c = c.substring(1, c.length() - 1);
                            cs.classVal = c;
                        }
                        case "expandZeroConditions" -> cs.expandZeroConditions.add(v);
                    }
                } catch (NumberFormatException ignored) {}
            }
            return findConstantMatches(mn, cs, lo, hi);
        }
        if ("JUMP".equals(kind)) {
            for (int i = lo; i <= hi; i++) {
                AbstractInsnNode insn = mn.instructions.get(i);
                if (insn instanceof JumpInsnNode && (at.opcode < 0 || insn.getOpcode() == at.opcode)) matches.add(i);
            }
            return matches;
        }
        if ("STORE".equals(kind) || "LOAD".equals(kind)) {
            boolean isStore = "STORE".equals(kind);
            for (int i = lo; i <= hi; i++) {
                int op = mn.instructions.get(i).getOpcode();
                if (at.opcode >= 0) { if (op == at.opcode) matches.add(i); }
                else if (isStore && op >= Opcodes.ISTORE && op <= Opcodes.ASTORE) matches.add(i);
                else if (!isStore && op >= Opcodes.ILOAD && op <= Opcodes.ALOAD) matches.add(i);
            }
            return matches;
        }
        if (kind.contains("EXPRESSION") || "CUSTOM".equals(kind)) return null;
        if ("INSTANCEOF".equals(kind) || "CHECKCAST".equals(kind)) {
            int expectedOp = "INSTANCEOF".equals(kind) ? Opcodes.INSTANCEOF : Opcodes.CHECKCAST;
            String t = at.target;
            if (t != null) {
                t = t.trim().replace('.', '/');
                if (t.startsWith("L") && t.endsWith(";")) t = t.substring(1, t.length() - 1);
            }
            for (int i = lo; i <= hi; i++) {
                AbstractInsnNode insn = mn.instructions.get(i);
                if (insn instanceof TypeInsnNode tin && tin.getOpcode() == expectedOp
                        && (t == null || t.isEmpty() || t.equals(tin.desc))) matches.add(i);
            }
            return matches;
        }
        if (at.opcode >= 0) {
            for (int i = lo; i <= hi; i++) if (mn.instructions.get(i).getOpcode() == at.opcode) matches.add(i);
            return matches;
        }
        return null;
    }

    private static List<Integer> findConstantMatches(MethodNode mn, ConstantSpec cs, int lo, int hi) {
        List<Integer> matches = new ArrayList<>();
        if (!(cs.hasInt || cs.hasFloat || cs.hasLong || cs.hasDouble || cs.hasString || cs.hasClass || cs.hasNull)) return null;
        for (int i = lo; i <= hi; i++) {
            AbstractInsnNode insn = mn.instructions.get(i);
            int op = insn.getOpcode();
            if (cs.hasNull && op == Opcodes.ACONST_NULL) { matches.add(i); continue; }
            if (cs.hasInt) {
                Integer val = getIntConst(insn);
                if (val != null && val == cs.intVal) { matches.add(i); continue; }
                if (cs.intVal == 0 && !cs.expandZeroConditions.isEmpty() && insn instanceof JumpInsnNode
                        && op >= Opcodes.IFEQ && op <= Opcodes.IFLE) { matches.add(i); continue; }
            }
            if (cs.hasFloat) {
                Float val = getFloatConst(insn);
                if (val != null && Float.compare(val, cs.floatVal) == 0) { matches.add(i); continue; }
            }
            if (cs.hasLong) {
                Long val = getLongConst(insn);
                if (val != null && val == cs.longVal) { matches.add(i); continue; }
            }
            if (cs.hasDouble) {
                Double val = getDoubleConst(insn);
                if (val != null && Double.compare(val, cs.doubleVal) == 0) { matches.add(i); continue; }
            }
            if (cs.hasString && insn instanceof LdcInsnNode ldc && cs.stringVal.equals(ldc.cst)) { matches.add(i); continue; }
            if (cs.hasClass && insn instanceof LdcInsnNode ldc && ldc.cst instanceof Type t && cs.classVal.equals(t.getInternalName())) matches.add(i);
        }
        return matches;
    }

    private static Integer getIntConst(AbstractInsnNode insn) {
        int op = insn.getOpcode();
        if (op >= Opcodes.ICONST_M1 && op <= Opcodes.ICONST_5) return op - Opcodes.ICONST_0;
        if (insn instanceof IntInsnNode iin && (op == Opcodes.BIPUSH || op == Opcodes.SIPUSH)) return iin.operand;
        if (insn instanceof LdcInsnNode ldc && ldc.cst instanceof Integer iv) return iv;
        return null;
    }

    private static Float getFloatConst(AbstractInsnNode insn) {
        int op = insn.getOpcode();
        if (op == Opcodes.FCONST_0) return 0f;
        if (op == Opcodes.FCONST_1) return 1f;
        if (op == Opcodes.FCONST_2) return 2f;
        if (insn instanceof LdcInsnNode ldc && ldc.cst instanceof Float fv) return fv;
        return null;
    }

    private static Long getLongConst(AbstractInsnNode insn) {
        int op = insn.getOpcode();
        if (op == Opcodes.LCONST_0) return 0L;
        if (op == Opcodes.LCONST_1) return 1L;
        if (insn instanceof LdcInsnNode ldc && ldc.cst instanceof Long lv) return lv;
        return null;
    }

    private static Double getDoubleConst(AbstractInsnNode insn) {
        int op = insn.getOpcode();
        if (op == Opcodes.DCONST_0) return 0.0;
        if (op == Opcodes.DCONST_1) return 1.0;
        if (insn instanceof LdcInsnNode ldc && ldc.cst instanceof Double dv) return dv;
        return null;
    }

    private static int[] resolveSliceRange(MethodNode mn, SliceSpec slice) {
        int start = 0;
        int end = mn.instructions.size() - 1;
        if (slice == null) return new int[]{start, end};
        if (slice.from != null) {
            List<Integer> fm = findAtMatches(mn, slice.from, 0, end);
            if (fm == null) return null;
            if (fm.isEmpty()) return new int[]{-1, -1};
            int pick = slice.from.ordinal >= 0 ? slice.from.ordinal : 0;
            if (pick >= fm.size()) return new int[]{-1, -1};
            start = fm.get(pick);
        }
        if (slice.to != null) {
            List<Integer> tm = findAtMatches(mn, slice.to, start, end);
            if (tm == null) return null;
            if (tm.isEmpty()) return new int[]{-1, -1};
            int pick = slice.to.ordinal >= 0 ? slice.to.ordinal : 0;
            if (pick >= tm.size()) return new int[]{-1, -1};
            end = tm.get(pick);
        }
        return new int[]{start, end};
    }

    static final class ExactTypeInterpreter extends BasicInterpreter {
        private final Map<String, List<String>> parentsMap;

        ExactTypeInterpreter(Map<String, List<String>> parentsMap) {
            super(Opcodes.ASM9);
            this.parentsMap = parentsMap;
        }

        @Override
        public BasicValue newValue(Type type) {
            if (type == null) return BasicValue.UNINITIALIZED_VALUE;
            if (type.getSort() == Type.VOID) return null;
            if (type.getSort() == Type.OBJECT || type.getSort() == Type.ARRAY) return new BasicValue(type);
            return super.newValue(type);
        }

        @Override
        public BasicValue newOperation(AbstractInsnNode insn) throws AnalyzerException {
            if (insn.getOpcode() == Opcodes.NEW) return newValue(Type.getObjectType(((TypeInsnNode) insn).desc));
            if (insn.getOpcode() == Opcodes.ACONST_NULL) return new BasicValue(Type.getObjectType("null"));
            if (insn.getOpcode() == Opcodes.LDC) {
                Object cst = ((LdcInsnNode) insn).cst;
                if (cst instanceof String) return newValue(Type.getObjectType("java/lang/String"));
                if (cst instanceof Type) return newValue(Type.getObjectType("java/lang/Class"));
            }
            return super.newOperation(insn);
        }

        @Override
        public BasicValue unaryOperation(AbstractInsnNode insn, BasicValue value) throws AnalyzerException {
            if (insn.getOpcode() == Opcodes.CHECKCAST) return newValue(Type.getObjectType(((TypeInsnNode) insn).desc));
            if (insn.getOpcode() == Opcodes.NEWARRAY) {
                return switch (((IntInsnNode) insn).operand) {
                    case Opcodes.T_BOOLEAN -> newValue(Type.getType("[Z"));
                    case Opcodes.T_CHAR -> newValue(Type.getType("[C"));
                    case Opcodes.T_BYTE -> newValue(Type.getType("[B"));
                    case Opcodes.T_SHORT -> newValue(Type.getType("[S"));
                    case Opcodes.T_INT -> newValue(Type.getType("[I"));
                    case Opcodes.T_FLOAT -> newValue(Type.getType("[F"));
                    case Opcodes.T_DOUBLE -> newValue(Type.getType("[D"));
                    case Opcodes.T_LONG -> newValue(Type.getType("[J"));
                    default -> super.unaryOperation(insn, value);
                };
            }
            if (insn.getOpcode() == Opcodes.ANEWARRAY) {
                String d = ((TypeInsnNode) insn).desc;
                return newValue(Type.getType("[" + (d.startsWith("[") ? d : "L" + d + ";")));
            }
            return super.unaryOperation(insn, value);
        }

        @Override
        public BasicValue binaryOperation(AbstractInsnNode insn, BasicValue v1, BasicValue v2) throws AnalyzerException {
            if (insn.getOpcode() == Opcodes.AALOAD && v1 != null && v1.getType() != null && v1.getType().getSort() == Type.ARRAY) {
                String d = v1.getType().getDescriptor();
                if (d.length() > 1) return newValue(Type.getType(d.substring(1)));
            }
            return super.binaryOperation(insn, v1, v2);
        }

        @Override
        public BasicValue merge(BasicValue v1, BasicValue v2) {
            if (v1.equals(v2)) return v1;
            Type t1 = v1.getType(), t2 = v2.getType();
            if (t1 != null && t2 != null) {
                if ("null".equals(t1.getInternalName()) && (t2.getSort() == Type.OBJECT || t2.getSort() == Type.ARRAY)) return v2;
                if ("null".equals(t2.getInternalName()) && (t1.getSort() == Type.OBJECT || t1.getSort() == Type.ARRAY)) return v1;
                if (t1.getSort() == Type.OBJECT && t2.getSort() == Type.OBJECT) {
                    return new BasicValue(Type.getObjectType(findCommonSuper(t1.getInternalName(), t2.getInternalName())));
                }
                if ((t1.getSort() == Type.OBJECT || t1.getSort() == Type.ARRAY)
                        && (t2.getSort() == Type.OBJECT || t2.getSort() == Type.ARRAY)) return BasicValue.REFERENCE_VALUE;
            }
            return super.merge(v1, v2);
        }

        private String findCommonSuper(String a, String b) {
            if (a.equals(b)) return a;
            Set<String> ancA = new LinkedHashSet<>();
            Deque<String> q = new ArrayDeque<>();
            q.add(a);
            while (!q.isEmpty()) {
                String cur = q.poll();
                if (!ancA.add(cur)) continue;
                List<String> ps = parentsMap.get(cur);
                if (ps != null && !ps.isEmpty()) q.add(ps.get(0));
            }
            q.add(b);
            Set<String> seenB = new HashSet<>();
            while (!q.isEmpty()) {
                String cur = q.poll();
                if (!seenB.add(cur)) continue;
                if (ancA.contains(cur)) return cur;
                List<String> ps = parentsMap.get(cur);
                if (ps != null && !ps.isEmpty()) q.add(ps.get(0));
            }
            return "java/lang/Object";
        }
    }

    private static Frame<BasicValue>[] analyzeFrames(String owner, MethodNode mn) {
        try {
            return new Analyzer<>(new ExactTypeInterpreter(INTER_PARENTS)).analyze(owner, mn);
        } catch (Exception e) {
            return null;
        }
    }

    private static List<String> getLocalTypesAt(Frame<BasicValue>[] frames, int insnIdx, int firstLocalSlot) {
        if (frames == null || insnIdx < 0 || insnIdx >= frames.length || frames[insnIdx] == null) return null;
        Frame<BasicValue> f = frames[insnIdx];
        List<String> out = new ArrayList<>();
        for (int s = firstLocalSlot; s < f.getLocals(); s++) {
            BasicValue v = f.getLocal(s);
            if (v == null || v == BasicValue.UNINITIALIZED_VALUE) out.add("TOP");
            else if (v.getType() != null) { out.add(v.getType().getDescriptor()); if (v.getSize() == 2) s++; }
            else out.add("REF");
        }
        return out;
    }

    private static int firstNonParamSlot(MethodNode mn) {
        int slot = ((mn.access & Opcodes.ACC_STATIC) != 0) ? 0 : 1;
        for (Type arg : Type.getArgumentTypes(mn.desc)) slot += arg.getSize();
        return slot;
    }

    private static List<String> nonTopPrefix(List<String> locs, int limit) {
        List<String> out = new ArrayList<>();
        for (String s : locs) {
            if ("TOP".equals(s)) continue;
            out.add(s);
            if (out.size() >= limit) break;
        }
        return out;
    }

    private static String slotType(Frame<BasicValue> f, int slot) {
        if (slot < 0 || slot >= f.getLocals()) return "OOB";
        BasicValue v = f.getLocal(slot);
        if (v == null || v == BasicValue.UNINITIALIZED_VALUE) return "TOP";
        return v.getType() != null ? v.getType().getDescriptor() : "REF";
    }

    private static int countMatchingSlots(Frame<BasicValue> f, String targetDesc) {
        int count = 0;
        for (int s = 0; s < f.getLocals(); s++) {
            BasicValue v = f.getLocal(s);
            if (v == null || v == BasicValue.UNINITIALIZED_VALUE) continue;
            Type t = v.getType();
            if (t != null) {
                String d = t.getDescriptor();
                if (d.equals(targetDesc)) count++;
                else if ("I".equals(d) && ("Z".equals(targetDesc) || "B".equals(targetDesc) || "C".equals(targetDesc) || "S".equals(targetDesc))) count++;
                if (v.getSize() == 2) s++;
            }
        }
        return count;
    }

    private static String formatInjectionPoint(AnnotationNode ann, String annType, Refmap refmap, String mixinClass, boolean defaultRemap) {
        if ("@Overwrite".equals(annType) || "@WrapMethod".equals(annType)) return annType.substring(1);
        Boolean ar = (Boolean) getAnnValue(ann, "remap");
        boolean remap = ar != null ? ar : defaultRemap;
        List<String> parts = new ArrayList<>();
        Object atObj = getAnnValue(ann, "at");
        if (atObj instanceof AnnotationNode aan) parts.add(formatAt(parseAt(aan, refmap, mixinClass, remap)));
        else if (atObj instanceof List<?> list) {
            for (Object o : list) if (o instanceof AnnotationNode aan) parts.add(formatAt(parseAt(aan, refmap, mixinClass, remap)));
        }
        if (getAnnValue(ann, "constant") != null) parts.add("CONSTANT");
        Object locObj = getAnnValue(ann, "locals");
        if (locObj instanceof String[] arr && arr.length == 2 && !"NO_CAPTURE".equals(arr[1])) parts.add("locals=" + arr[1]);
        return String.join(" | ", parts);
    }

    private static String formatAt(AtSpec at) {
        StringBuilder sb = new StringBuilder();
        sb.append(at.value != null ? at.value : "?");
        if (at.target != null && !at.target.isEmpty()) sb.append(" ").append(at.target);
        if (at.ordinal >= 0) sb.append(" [ordinal=").append(at.ordinal).append("]");
        return sb.toString();
    }

    private static List<MethodNode> resolveTargetMethods(ClassNode targetCn, String selector, String fallbackDesc) {
        List<MethodNode> out = new ArrayList<>();
        if (selector == null || selector.isEmpty()) return out;
        TargetMember tm = parseTargetSelector(selector);
        if (tm == null) return out;
        String name = tm.name;
        String desc = tm.desc != null ? tm.desc : fallbackDesc;
        if ("*".equals(name)) { out.addAll(targetCn.methods); return out; }
        for (MethodNode mn : targetCn.methods) {
            if (name != null && !name.equals(mn.name)) continue;
            if (desc != null && !desc.equals(mn.desc)) continue;
            out.add(mn);
        }
        if (out.isEmpty() && name != null && desc != null && fallbackDesc != null) {
            for (MethodNode mn : targetCn.methods) if (name.equals(mn.name)) out.add(mn);
        }
        return out;
    }

    private static MethodNode findMethod(ClassNode cn, String name, String desc) {
        for (MethodNode mn : cn.methods) if (mn.name.equals(name) && mn.desc.equals(desc)) return mn;
        return null;
    }
}
