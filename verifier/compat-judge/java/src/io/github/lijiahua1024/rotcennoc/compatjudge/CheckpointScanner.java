package io.github.lijiahua1024.rotcennoc.compatjudge;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.IincInsnNode;
import org.objectweb.asm.tree.IntInsnNode;
import org.objectweb.asm.tree.InvokeDynamicInsnNode;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.MultiANewArrayInsnNode;
import org.objectweb.asm.tree.TypeInsnNode;
import org.objectweb.asm.tree.VarInsnNode;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipInputStream;

/**
 * Static checkpoint scanner for compat targets (D33, task 30 item 2).
 *
 * <p>Scans every target mod jar and lists every server-applicable Mixin injection/overwrite that
 * targets either:
 * <ol>
 *   <li>a Minecraft method modified by Forge (manifest replace/conflict/superseded or bytecode diff
 *       between vanilla and Forge), or</li>
 *   <li>a Minecraft method whose call site was removed by Forge inside a Forge-modified method
 *       (matched polymorphically across the Minecraft class hierarchy for virtual/interface calls).</li>
 * </ol>
 * Also emits {@code allTargetMixins} (and {@code forgeEventHandlers} for Forge targets) so the
 * runtime probe agent observes execution counts and return values of every mod-injected handler.
 *
 * <p>Usage: CheckpointScanner manifest.json mojang-map.txt mcp.zip intermediary.jar
 * vanilla-server-srg.jar forge-client.jar input.json out.json
 */
public final class CheckpointScanner {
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
    private static final Set<String> IGNORED_CALLEES = Set.of("<init>", "<clinit>", "equals", "hashCode", "toString");
    private static final Pattern MIXIN_CONFIGS_MANIFEST = Pattern.compile("(?m)^MixinConfigs:\\s*([^\\r\\n]+)");

    static final class Input {
        String loader = "fabric";
        String fabricApiJar = "";
        List<Target> targets = new ArrayList<>();
    }

    static final class Target {
        String mod_id;
        String jar;
    }

    record RemovedCall(
            String calleeOwnerInter,
            String calleeNameInter,
            String calleeDescInter,
            boolean exactOwnerOnly,
            String callerMoj,
            String callerInter
    ) {}

    static final class Refmap {
        final Map<String, Map<String, String>> mappings = new HashMap<>();

        static Refmap parse(String text) {
            Refmap r = new Refmap();
            try {
                JsonObject root = JsonParser.parseString(text).getAsJsonObject();
                if (root.has("mappings") && root.get("mappings").isJsonObject()) {
                    load(r, root.getAsJsonObject("mappings"));
                }
                if (root.has("data") && root.get("data").isJsonObject()) {
                    JsonObject data = root.getAsJsonObject("data");
                    for (String key : List.of("named:intermediary", "searge")) {
                        if (data.has(key) && data.get(key).isJsonObject()) {
                            load(r, data.getAsJsonObject(key));
                        }
                    }
                }
            } catch (Exception ignored) {
            }
            return r;
        }

        private static void load(Refmap r, JsonObject obj) {
            for (Map.Entry<String, JsonElement> e : obj.entrySet()) {
                if (!e.getValue().isJsonObject()) {
                    continue;
                }
                Map<String, String> m = r.mappings.computeIfAbsent(e.getKey(), k -> new HashMap<>());
                for (Map.Entry<String, JsonElement> me : e.getValue().getAsJsonObject().entrySet()) {
                    if (me.getValue().isJsonPrimitive()) {
                        m.put(me.getKey(), me.getValue().getAsString());
                    }
                }
            }
        }

        String remap(String mixinInternal, String raw) {
            if (raw == null) {
                return null;
            }
            Map<String, String> m = mappings.get(mixinInternal);
            if (m != null && m.containsKey(raw)) {
                return m.get(raw);
            }
            m = mappings.get(mixinInternal.replace('/', '.'));
            if (m != null && m.containsKey(raw)) {
                return m.get(raw);
            }
            return raw;
        }
    }

    public static void main(String[] args) throws IOException {
        if (args.length != 8) {
            System.err.println("Usage: CheckpointScanner manifest.json mojang-map.txt mcp.zip intermediary.jar "
                    + "vanilla-server-srg.jar forge-client.jar input.json out.json");
            System.exit(2);
        }
        Path manifestPath = Path.of(args[0]);
        MappingTable mappings = MappingTable.load(Path.of(args[1]), Path.of(args[2]), Path.of(args[3]));
        Path vanillaServerJar = Path.of(args[4]);
        Path forgePatchedJar = Path.of(args[5]);
        Input input = new Gson().fromJson(Files.readString(Path.of(args[6]), StandardCharsets.UTF_8), Input.class);
        Path outPath = Path.of(args[7]);

        mappings.loadHierarchyFromSrgJar(vanillaServerJar);
        mappings.loadHierarchyFromSrgJar(forgePatchedJar);

        Set<String> forgeModifiedMethods = loadManifestModifiedMethods(manifestPath);
        Map<String, ClassNode> vanillaServer = readMcClasses(vanillaServerJar);
        Map<String, ClassNode> forgeClasses = readMcClasses(forgePatchedJar);

        // Index server-side vanilla methods in Intermediary: interClass -> Set<interName+interDesc>
        Map<String, Set<String>> serverInterMethods = new HashMap<>();
        // Removed calls indexed by (interName + interDesc) -> list of RemovedCall
        Map<String, List<RemovedCall>> removedCallsBySig = new HashMap<>();

        for (Map.Entry<String, ClassNode> entry : vanillaServer.entrySet()) {
            String mojCls = entry.getKey();
            String interCls = mappings.mapMojClassToInter(mojCls);
            ClassNode vcn = entry.getValue();
            ClassNode fcn = forgeClasses.get(mojCls);
            Map<String, MethodNode> forgeBySig = new HashMap<>();
            if (fcn != null && fcn.methods != null) {
                for (MethodNode fm : fcn.methods) {
                    forgeBySig.put(fm.name + fm.desc, fm);
                }
            }
            Set<String> clsInterMethods = serverInterMethods.computeIfAbsent(interCls, k -> new LinkedHashSet<>());
            if (vcn.methods == null) {
                continue;
            }
            for (MethodNode vmn : vcn.methods) {
                String interName = mappings.mapSrgMethodToInter(mojCls, vmn.name, vmn.desc);
                String interDesc = mappings.remapMojDescToInter(vmn.desc);
                String interSig = interName + interDesc;
                clsInterMethods.add(interSig);

                String interKey = interCls + "#" + interSig;
                MethodNode fmn = forgeBySig.get(vmn.name + vmn.desc);
                boolean modified = forgeModifiedMethods.contains(interKey) || fmn == null || !insnsEqual(vmn, fmn);
                if (!modified) {
                    continue;
                }
                forgeModifiedMethods.add(interKey);

                Map<String, Integer> vCalls = countMcCalls(vmn, mappings);
                Map<String, Integer> fCalls = fmn != null ? countMcCalls(fmn, mappings) : Map.of();
                String callerMoj = mojCls + "#" + mappings.mapSrgMethodToMojName(mojCls, vmn.name, vmn.desc) + vmn.desc;
                for (Map.Entry<String, Integer> ce : vCalls.entrySet()) {
                    int fc = fCalls.getOrDefault(ce.getKey(), 0);
                    if (ce.getValue() > fc) {
                        String[] parts = ce.getKey().split("\\|", 4);
                        boolean exactOnly = "1".equals(parts[0]);
                        String calleeOwner = parts[1];
                        String calleeName = parts[2];
                        String calleeDesc = parts[3];
                        removedCallsBySig.computeIfAbsent(calleeName + calleeDesc, k -> new ArrayList<>())
                                .add(new RemovedCall(calleeOwner, calleeName, calleeDesc, exactOnly, callerMoj, interKey));
                    }
                }
            }
        }

        Set<String> fapiSubIds = new HashSet<>();
        if (input.fabricApiJar != null && !input.fabricApiJar.isEmpty() && Files.isRegularFile(Path.of(input.fabricApiJar))) {
            collectFabricModIds(Files.readAllBytes(Path.of(input.fabricApiJar)), fapiSubIds);
        }

        List<Map<String, Object>> checkpoints = new ArrayList<>();
        List<Map<String, Object>> allTargetMixins = new ArrayList<>();
        List<Map<String, Object>> forgeEventHandlers = new ArrayList<>();
        List<Map<String, Object>> skippedClientOnly = new ArrayList<>();
        Set<String> seenCheckpoints = new HashSet<>();
        Set<String> seenMixins = new HashSet<>();

        for (Target target : input.targets) {
            Path jarPath = Path.of(target.jar);
            if (!Files.isRegularFile(jarPath)) {
                continue;
            }
            byte[] jarBytes = Files.readAllBytes(jarPath);
            if ("forge".equals(input.loader)) {
                scanForgeMod(jarBytes, target.mod_id, mappings, serverInterMethods, forgeModifiedMethods,
                        removedCallsBySig, checkpoints, allTargetMixins, forgeEventHandlers, skippedClientOnly,
                        seenCheckpoints, seenMixins);
            } else {
                scanFabricMod(jarBytes, target.mod_id, fapiSubIds, mappings, serverInterMethods, forgeModifiedMethods,
                        removedCallsBySig, checkpoints, allTargetMixins, skippedClientOnly,
                        seenCheckpoints, seenMixins);
            }
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("format", 1);
        out.put("loader", input.loader);
        out.put("forgeModifiedCount", forgeModifiedMethods.size());
        out.put("removedCallSignatureCount", removedCallsBySig.size());
        out.put("checkpoints", checkpoints);
        out.put("allTargetMixins", allTargetMixins);
        out.put("forgeEventHandlers", forgeEventHandlers);
        out.put("skippedClientOnly", skippedClientOnly);
        if (outPath.getParent() != null) {
            Files.createDirectories(outPath.getParent());
        }
        Files.writeString(outPath, new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create().toJson(out) + "\n",
                StandardCharsets.UTF_8);
    }

    private static Set<String> loadManifestModifiedMethods(Path manifestPath) throws IOException {
        Set<String> modified = new HashSet<>();
        JsonObject root = JsonParser.parseString(Files.readString(manifestPath, StandardCharsets.UTF_8)).getAsJsonObject();
        if (root.has("classes") && root.get("classes").isJsonArray()) {
            for (JsonElement el : root.getAsJsonArray("classes")) {
                JsonObject co = el.getAsJsonObject();
                String interCls = co.get("inter").getAsString();
                if (co.has("methods") && co.get("methods").isJsonArray()) {
                    for (JsonElement mel : co.getAsJsonArray("methods")) {
                        JsonObject mo = mel.getAsJsonObject();
                        String action = mo.has("action") ? mo.get("action").getAsString() : "";
                        if ("replace".equals(action) || "conflict".equals(action)) {
                            modified.add(interCls + "#" + mo.get("inter").getAsString() + mo.get("desc_inter").getAsString());
                        }
                    }
                }
                if (co.has("superseded_vanilla_methods") && co.get("superseded_vanilla_methods").isJsonArray()) {
                    for (JsonElement sel : co.getAsJsonArray("superseded_vanilla_methods")) {
                        modified.add(interCls + "#" + sel.getAsString());
                    }
                }
            }
        }
        return modified;
    }

    private static Map<String, ClassNode> readMcClasses(Path jar) throws IOException {
        Map<String, ClassNode> out = new LinkedHashMap<>();
        try (ZipFile zf = new ZipFile(jar.toFile())) {
            Enumeration<? extends ZipEntry> en = zf.entries();
            while (en.hasMoreElements()) {
                ZipEntry ze = en.nextElement();
                if (ze.isDirectory() || !ze.getName().endsWith(".class")) {
                    continue;
                }
                String name = ze.getName().substring(0, ze.getName().length() - 6);
                if (!name.startsWith("net/minecraft/") && !name.startsWith("com/mojang/")) {
                    continue;
                }
                try (InputStream is = zf.getInputStream(ze)) {
                    ClassNode cn = new ClassNode();
                    new ClassReader(is.readAllBytes()).accept(cn, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
                    out.put(cn.name, cn);
                }
            }
        }
        return out;
    }

    private static Map<String, Integer> countMcCalls(MethodNode mn, MappingTable mappings) {
        Map<String, Integer> counts = new HashMap<>();
        if (mn.instructions == null) {
            return counts;
        }
        for (AbstractInsnNode insn = mn.instructions.getFirst(); insn != null; insn = insn.getNext()) {
            if (!(insn instanceof MethodInsnNode call)) {
                continue;
            }
            if (!call.owner.startsWith("net/minecraft/") && !call.owner.startsWith("com/mojang/")) {
                continue;
            }
            String interOwner = mappings.mapMojClassToInter(call.owner);
            String interName = mappings.mapSrgMethodToInter(call.owner, call.name, call.desc);
            if (IGNORED_CALLEES.contains(interName) || interName.startsWith("lambda$") || interName.startsWith("access$")) {
                continue;
            }
            String interDesc = mappings.remapMojDescToInter(call.desc);
            boolean exactOnly = call.getOpcode() == Opcodes.INVOKESTATIC || call.getOpcode() == Opcodes.INVOKESPECIAL;
            String key = (exactOnly ? "1" : "0") + "|" + interOwner + "|" + interName + "|" + interDesc;
            counts.merge(key, 1, Integer::sum);
        }
        return counts;
    }

    private static void collectFabricModIds(byte[] jarBytes, Set<String> out) {
        try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(jarBytes))) {
            ZipEntry ze;
            while ((ze = zis.getNextEntry()) != null) {
                if (ze.isDirectory()) {
                    continue;
                }
                if ("fabric.mod.json".equals(ze.getName())) {
                    try {
                        JsonObject o = JsonParser.parseString(new String(zis.readAllBytes(), StandardCharsets.UTF_8))
                                .getAsJsonObject();
                        if (o.has("id")) {
                            out.add(o.get("id").getAsString());
                        }
                    } catch (Exception ignored) {
                    }
                } else if (ze.getName().startsWith("META-INF/jars/") && ze.getName().endsWith(".jar")) {
                    collectFabricModIds(zis.readAllBytes(), out);
                }
            }
        } catch (Exception ignored) {
        }
    }

    private static Map<String, byte[]> readZipEntries(byte[] jarBytes) throws IOException {
        Map<String, byte[]> entries = new HashMap<>();
        try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(jarBytes))) {
            ZipEntry ze;
            while ((ze = zis.getNextEntry()) != null) {
                if (!ze.isDirectory()) {
                    entries.put(ze.getName(), zis.readAllBytes());
                }
            }
        }
        return entries;
    }

    private static void scanFabricMod(
            byte[] jarBytes,
            String modId,
            Set<String> fapiSubIds,
            MappingTable mappings,
            Map<String, Set<String>> serverInterMethods,
            Set<String> forgeModifiedMethods,
            Map<String, List<RemovedCall>> removedCallsBySig,
            List<Map<String, Object>> checkpoints,
            List<Map<String, Object>> allTargetMixins,
            List<Map<String, Object>> skippedClientOnly,
            Set<String> seenCheckpoints,
            Set<String> seenMixins
    ) throws IOException {
        Map<String, byte[]> entries = readZipEntries(jarBytes);
        JsonObject fmj = null;
        if (entries.containsKey("fabric.mod.json")) {
            fmj = JsonParser.parseString(new String(entries.get("fabric.mod.json"), StandardCharsets.UTF_8))
                    .getAsJsonObject();
            String subId = fmj.has("id") ? fmj.get("id").getAsString() : null;
            if (subId != null && fapiSubIds.contains(subId)) {
                return;
            }
        }
        if (fmj != null && fmj.has("mixins") && fmj.get("mixins").isJsonArray()) {
            for (JsonElement el : fmj.getAsJsonArray("mixins")) {
                String cfgName = null;
                String env = "*";
                if (el.isJsonPrimitive()) {
                    cfgName = el.getAsString();
                } else if (el.isJsonObject() && el.getAsJsonObject().has("config")) {
                    cfgName = el.getAsJsonObject().get("config").getAsString();
                    if (el.getAsJsonObject().has("environment")) {
                        env = el.getAsJsonObject().get("environment").getAsString();
                    }
                }
                if ("client".equalsIgnoreCase(env) || cfgName == null || !entries.containsKey(cfgName)) {
                    if ("client".equalsIgnoreCase(env) && cfgName != null) {
                        skippedClientOnly.add(Map.of("mod_id", modId, "mixin_config", cfgName, "reason", "client_env_config"));
                    }
                    continue;
                }
                scanMixinConfig(entries, cfgName, modId, false, mappings, serverInterMethods, forgeModifiedMethods,
                        removedCallsBySig, checkpoints, allTargetMixins, skippedClientOnly, seenCheckpoints, seenMixins);
            }
        }
        for (Map.Entry<String, byte[]> e : entries.entrySet()) {
            if (e.getKey().startsWith("META-INF/jars/") && e.getKey().endsWith(".jar")) {
                scanFabricMod(e.getValue(), modId, fapiSubIds, mappings, serverInterMethods, forgeModifiedMethods,
                        removedCallsBySig, checkpoints, allTargetMixins, skippedClientOnly, seenCheckpoints, seenMixins);
            }
        }
    }

    private static void scanForgeMod(
            byte[] jarBytes,
            String modId,
            MappingTable mappings,
            Map<String, Set<String>> serverInterMethods,
            Set<String> forgeModifiedMethods,
            Map<String, List<RemovedCall>> removedCallsBySig,
            List<Map<String, Object>> checkpoints,
            List<Map<String, Object>> allTargetMixins,
            List<Map<String, Object>> forgeEventHandlers,
            List<Map<String, Object>> skippedClientOnly,
            Set<String> seenCheckpoints,
            Set<String> seenMixins
    ) throws IOException {
        Map<String, byte[]> entries = readZipEntries(jarBytes);
        byte[] manifestBytes = entries.get("META-INF/MANIFEST.MF");
        if (manifestBytes != null) {
            String text = new String(manifestBytes, StandardCharsets.UTF_8);
            Matcher m = MIXIN_CONFIGS_MANIFEST.matcher(text);
            if (m.find()) {
                for (String raw : m.group(1).split(",")) {
                    String cfgName = raw.trim();
                    if (!cfgName.isEmpty() && entries.containsKey(cfgName)) {
                        scanMixinConfig(entries, cfgName, modId, true, mappings, serverInterMethods, forgeModifiedMethods,
                                removedCallsBySig, checkpoints, allTargetMixins, skippedClientOnly, seenCheckpoints, seenMixins);
                    }
                }
            }
        }
        // Scan Forge mod classes for @SubscribeEvent or Event-typed listener methods (including lambdas)
        for (Map.Entry<String, byte[]> e : entries.entrySet()) {
            if (!e.getKey().endsWith(".class") || e.getKey().startsWith("META-INF/")) {
                continue;
            }
            ClassNode cn = new ClassNode();
            new ClassReader(e.getValue()).accept(cn, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
            if (cn.methods == null) {
                continue;
            }
            for (MethodNode mn : cn.methods) {
                if ((mn.access & (Opcodes.ACC_ABSTRACT | Opcodes.ACC_NATIVE)) != 0) {
                    continue;
                }
                boolean hasSub = findAnnotation(mn.visibleAnnotations, mn.invisibleAnnotations,
                        "Lnet/minecraftforge/eventbus/api/SubscribeEvent;") != null;
                boolean eventParam = false;
                for (Type arg : Type.getArgumentTypes(mn.desc)) {
                    if (arg.getSort() == Type.OBJECT && arg.getInternalName().startsWith("net/minecraftforge/event/")) {
                        eventParam = true;
                        break;
                    }
                }
                if (hasSub || eventParam) {
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("id", cn.name.replace('/', '.') + "#" + mn.name + mn.desc);
                    row.put("mod_id", modId);
                    row.put("class_internal", cn.name);
                    row.put("method_name", mn.name);
                    row.put("method_desc", mn.desc);
                    forgeEventHandlers.add(row);
                }
            }
        }
    }

    private static void scanMixinConfig(
            Map<String, byte[]> entries,
            String cfgName,
            String modId,
            boolean isForgeTarget,
            MappingTable mappings,
            Map<String, Set<String>> serverInterMethods,
            Set<String> forgeModifiedMethods,
            Map<String, List<RemovedCall>> removedCallsBySig,
            List<Map<String, Object>> checkpoints,
            List<Map<String, Object>> allTargetMixins,
            List<Map<String, Object>> skippedClientOnly,
            Set<String> seenCheckpoints,
            Set<String> seenMixins
    ) {
        JsonObject cfg = JsonParser.parseString(new String(entries.get(cfgName), StandardCharsets.UTF_8)).getAsJsonObject();
        String pkg = cfg.has("package") ? cfg.get("package").getAsString().replace('.', '/') : "";
        Refmap refmap = new Refmap();
        if (cfg.has("refmap") && cfg.get("refmap").isJsonPrimitive()) {
            String rm = cfg.get("refmap").getAsString();
            if (entries.containsKey(rm)) {
                refmap = Refmap.parse(new String(entries.get(rm), StandardCharsets.UTF_8));
            }
        }
        if (cfg.has("client") && cfg.get("client").isJsonArray()) {
            for (JsonElement el : cfg.getAsJsonArray("client")) {
                if (el.isJsonPrimitive()) {
                    skippedClientOnly.add(Map.of("mod_id", modId, "mixin_config", cfgName,
                            "mixin_class", (pkg.isEmpty() ? "" : pkg + ".") + el.getAsString(), "reason", "client_section"));
                }
            }
        }
        List<String> rels = new ArrayList<>();
        for (String sec : List.of("mixins", "server")) {
            if (cfg.has(sec) && cfg.get(sec).isJsonArray()) {
                for (JsonElement el : cfg.getAsJsonArray(sec)) {
                    if (el.isJsonPrimitive()) {
                        rels.add(el.getAsString());
                    }
                }
            }
        }
        for (String rel : rels) {
            String mixinInternal = (pkg.isEmpty() ? "" : pkg + "/") + rel.replace('.', '/');
            byte[] clsBytes = entries.get(mixinInternal + ".class");
            if (clsBytes == null) {
                continue;
            }
            analyzeMixinClass(clsBytes, cfgName, mixinInternal, refmap, modId, isForgeTarget, mappings,
                    serverInterMethods, forgeModifiedMethods, removedCallsBySig, checkpoints, allTargetMixins,
                    skippedClientOnly, seenCheckpoints, seenMixins);
        }
    }

    private static void analyzeMixinClass(
            byte[] clsBytes,
            String cfgName,
            String mixinInternal,
            Refmap refmap,
            String modId,
            boolean isForgeTarget,
            MappingTable mappings,
            Map<String, Set<String>> serverInterMethods,
            Set<String> forgeModifiedMethods,
            Map<String, List<RemovedCall>> removedCallsBySig,
            List<Map<String, Object>> checkpoints,
            List<Map<String, Object>> allTargetMixins,
            List<Map<String, Object>> skippedClientOnly,
            Set<String> seenCheckpoints,
            Set<String> seenMixins
    ) {
        ClassNode cn = new ClassNode();
        new ClassReader(clsBytes).accept(cn, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        AnnotationNode mixinAnn = findAnnotation(cn.visibleAnnotations, cn.invisibleAnnotations,
                "Lorg/spongepowered/asm/mixin/Mixin;");
        if (mixinAnn == null) {
            return;
        }
        Boolean clsRemap = (Boolean) getAnnValue(mixinAnn, "remap");
        boolean defaultRemap = clsRemap == null || clsRemap;

        List<String> targets = new ArrayList<>();
        Object valObj = getAnnValue(mixinAnn, "value");
        if (valObj instanceof List<?> list) {
            for (Object item : list) {
                if (item instanceof Type t) {
                    targets.add(normalizeTargetClass(t.getInternalName(), isForgeTarget, mappings));
                }
            }
        }
        Object tgtObj = getAnnValue(mixinAnn, "targets");
        if (tgtObj instanceof List<?> list) {
            for (Object item : list) {
                String raw = String.valueOf(item).replace('.', '/');
                String mapped = defaultRemap ? refmap.remap(mixinInternal, raw) : raw;
                if (mapped.startsWith("L") && mapped.endsWith(";")) {
                    mapped = mapped.substring(1, mapped.length() - 1);
                }
                targets.add(normalizeTargetClass(mapped.replace('.', '/'), isForgeTarget, mappings));
            }
        }
        if (targets.isEmpty() || cn.methods == null) {
            return;
        }
        String mixinDot = mixinInternal.replace('/', '.');

        for (MethodNode mn : cn.methods) {
            List<AnnotationNode> allAnns = new ArrayList<>();
            if (mn.visibleAnnotations != null) {
                allAnns.addAll(mn.visibleAnnotations);
            }
            if (mn.invisibleAnnotations != null) {
                allAnns.addAll(mn.invisibleAnnotations);
            }
            for (AnnotationNode an : allAnns) {
                String annType = MIXIN_ANNS.get(an.desc);
                if (annType == null) {
                    continue;
                }
                Boolean mRemapObj = (Boolean) getAnnValue(an, "remap");
                boolean mRemap = mRemapObj != null ? mRemapObj : defaultRemap;

                List<String> selectors = new ArrayList<>();
                if ("@Overwrite".equals(annType)) {
                    String mapped = mRemap ? refmap.remap(mixinInternal, mn.name + mn.desc) : (mn.name + mn.desc);
                    if (mapped.equals(mn.name + mn.desc) && mRemap) {
                        String only = refmap.remap(mixinInternal, mn.name);
                        if (!only.equals(mn.name)) {
                            mapped = only;
                        }
                    }
                    selectors.add(mapped);
                } else {
                    Object mObj = getAnnValue(an, "method");
                    if (mObj instanceof List<?> list) {
                        for (Object o : list) {
                            String raw = String.valueOf(o);
                            selectors.add(mRemap ? refmap.remap(mixinInternal, raw) : raw);
                        }
                    } else if (mObj instanceof String s) {
                        selectors.add(mRemap ? refmap.remap(mixinInternal, s) : s);
                    }
                }

                for (String targetClassInter : targets) {
                    Set<String> classMethods = serverInterMethods.get(targetClassInter);
                    if (classMethods == null) {
                        skippedClientOnly.add(Map.of("mod_id", modId, "mixin_config", cfgName,
                                "mixin_class", mixinDot, "handler_name", mn.name,
                                "target_class_inter", targetClassInter, "reason", "target_not_in_server_jar"));
                        continue;
                    }
                    String targetClassMoj = mappings.mapInterClassToMoj(targetClassInter);
                    for (String sel : selectors) {
                        List<String> matchedSigs = resolveTargetSigs(classMethods, sel,
                                "@Overwrite".equals(annType) ? mn.desc : null, isForgeTarget, targetClassMoj, mappings);
                        for (String targetSigInter : matchedSigs) {
                            int p = targetSigInter.indexOf('(');
                            String mName = targetSigInter.substring(0, p);
                            String mDesc = targetSigInter.substring(p);
                            String targetMojSig = mappings.mapInterMethodToMojSig(targetClassInter, mName, mDesc);
                            String targetSrgSig = mappings.mapInterMethodToSrgSig(targetClassInter, mName, mDesc);
                            String id = mixinDot + "#" + mn.name + "@" + targetClassInter + "#" + targetSigInter;

                            if (seenMixins.add(id)) {
                                Map<String, Object> mRow = new LinkedHashMap<>();
                                mRow.put("id", id);
                                mRow.put("mod_id", modId);
                                mRow.put("mixin_config", cfgName);
                                mRow.put("mixin_class", mixinDot);
                                mRow.put("handler_name", mn.name);
                                mRow.put("handler_desc", mn.desc);
                                mRow.put("annotation", annType);
                                mRow.put("target_class_inter", targetClassInter);
                                mRow.put("target_class_moj", targetClassMoj);
                                mRow.put("target_method_inter", targetSigInter);
                                mRow.put("target_method_moj", targetMojSig);
                                mRow.put("target_method_srg", targetSrgSig);
                                allTargetMixins.add(mRow);
                            }

                            String methodKey = targetClassInter + "#" + targetSigInter;
                            boolean isForgeMod = forgeModifiedMethods.contains(methodKey);
                            TreeSet<String> removedBy = findRemovedCallers(targetClassInter, mName, mDesc,
                                    removedCallsBySig, mappings);
                            if ((isForgeMod || !removedBy.isEmpty()) && seenCheckpoints.add(id)) {
                                String reason = (isForgeMod && !removedBy.isEmpty()) ? "both"
                                        : (isForgeMod ? "forge_modified_method" : "removed_call_by_forge");
                                Map<String, Object> cRow = new LinkedHashMap<>();
                                cRow.put("id", id);
                                cRow.put("mod_id", modId);
                                cRow.put("mixin_config", cfgName);
                                cRow.put("mixin_class", mixinDot);
                                cRow.put("handler_name", mn.name);
                                cRow.put("handler_desc", mn.desc);
                                cRow.put("annotation", annType);
                                cRow.put("target_class_inter", targetClassInter);
                                cRow.put("target_class_moj", targetClassMoj);
                                cRow.put("target_method_inter", targetSigInter);
                                cRow.put("target_method_moj", targetMojSig);
                                cRow.put("target_method_srg", targetSrgSig);
                                cRow.put("reason", reason);
                                cRow.put("removed_by", new ArrayList<>(removedBy));
                                checkpoints.add(cRow);
                            }
                        }
                    }
                }
            }
        }
    }

    private static TreeSet<String> findRemovedCallers(
            String targetClassInter,
            String methodNameInter,
            String methodDescInter,
            Map<String, List<RemovedCall>> removedCallsBySig,
            MappingTable mappings
    ) {
        TreeSet<String> callers = new TreeSet<>();
        List<RemovedCall> candidates = removedCallsBySig.get(methodNameInter + methodDescInter);
        if (candidates == null) {
            return callers;
        }
        for (RemovedCall rc : candidates) {
            boolean ownerMatch = targetClassInter.equals(rc.calleeOwnerInter())
                    || (!rc.exactOwnerOnly() && (mappings.isInterSubtype(targetClassInter, rc.calleeOwnerInter())
                    || mappings.isInterSubtype(rc.calleeOwnerInter(), targetClassInter)));
            if (ownerMatch) {
                callers.add(rc.callerMoj());
            }
        }
        return callers;
    }

    private static String normalizeTargetClass(String internal, boolean isForgeTarget, MappingTable mappings) {
        if (isForgeTarget && (internal.startsWith("net/minecraft/") || internal.startsWith("com/mojang/"))) {
            return mappings.mapMojClassToInter(internal);
        }
        return internal;
    }

    private static List<String> resolveTargetSigs(
            Set<String> classMethods,
            String rawSelector,
            String overwriteDesc,
            boolean isForgeTarget,
            String targetClassMoj,
            MappingTable mappings
    ) {
        if (rawSelector == null || rawSelector.isEmpty()) {
            return List.of();
        }
        String sel = rawSelector.trim();
        int semi = sel.indexOf(';');
        if (sel.startsWith("L") && semi > 0 && semi + 1 < sel.length()) {
            sel = sel.substring(semi + 1);
        }
        if (isForgeTarget) {
            int p = sel.indexOf('(');
            if (p > 0) {
                String srgName = sel.substring(0, p);
                String mojDesc = sel.substring(p);
                sel = mappings.mapSrgMethodToInter(targetClassMoj, srgName, mojDesc)
                        + mappings.remapMojDescToInter(mojDesc);
            } else if (overwriteDesc != null) {
                sel = mappings.mapSrgMethodToInter(targetClassMoj, sel, overwriteDesc)
                        + mappings.remapMojDescToInter(overwriteDesc);
            }
        }
        List<String> matched = new ArrayList<>();
        if ("*".equals(sel)) {
            matched.addAll(classMethods);
            return matched;
        }
        if (sel.endsWith("*")) {
            String prefix = sel.substring(0, sel.length() - 1);
            for (String sig : classMethods) {
                if (sig.startsWith(prefix)) {
                    matched.add(sig);
                }
            }
            return matched;
        }
        if (sel.contains("(")) {
            if (classMethods.contains(sel)) {
                matched.add(sel);
            }
            return matched;
        }
        for (String sig : classMethods) {
            int p = sig.indexOf('(');
            if (p > 0 && sig.substring(0, p).equals(sel)) {
                if (overwriteDesc == null || sig.substring(p).equals(overwriteDesc)) {
                    matched.add(sig);
                }
            }
        }
        return matched;
    }

    private static AnnotationNode findAnnotation(List<AnnotationNode> vis, List<AnnotationNode> invis, String desc) {
        if (vis != null) {
            for (AnnotationNode an : vis) {
                if (desc.equals(an.desc)) {
                    return an;
                }
            }
        }
        if (invis != null) {
            for (AnnotationNode an : invis) {
                if (desc.equals(an.desc)) {
                    return an;
                }
            }
        }
        return null;
    }

    private static Object getAnnValue(AnnotationNode an, String key) {
        if (an == null || an.values == null) {
            return null;
        }
        for (int i = 0; i + 1 < an.values.size(); i += 2) {
            if (key.equals(an.values.get(i))) {
                return an.values.get(i + 1);
            }
        }
        return null;
    }

    private static boolean insnsEqual(MethodNode a, MethodNode b) {
        List<AbstractInsnNode> ia = realInsns(a);
        List<AbstractInsnNode> ib = realInsns(b);
        if (ia.size() != ib.size()) {
            return false;
        }
        for (int i = 0; i < ia.size(); i++) {
            AbstractInsnNode x = ia.get(i);
            AbstractInsnNode y = ib.get(i);
            if (x.getOpcode() != y.getOpcode() || x.getType() != y.getType()) {
                return false;
            }
            if (x instanceof MethodInsnNode mx && y instanceof MethodInsnNode my) {
                if (!mx.owner.equals(my.owner) || !mx.name.equals(my.name) || !mx.desc.equals(my.desc)) {
                    return false;
                }
            } else if (x instanceof FieldInsnNode fx && y instanceof FieldInsnNode fy) {
                if (!fx.owner.equals(fy.owner) || !fx.name.equals(fy.name) || !fx.desc.equals(fy.desc)) {
                    return false;
                }
            } else if (x instanceof TypeInsnNode tx && y instanceof TypeInsnNode ty) {
                if (!tx.desc.equals(ty.desc)) {
                    return false;
                }
            } else if (x instanceof LdcInsnNode lx && y instanceof LdcInsnNode ly) {
                if (!String.valueOf(lx.cst).equals(String.valueOf(ly.cst))) {
                    return false;
                }
            } else if (x instanceof IntInsnNode ix && y instanceof IntInsnNode iy) {
                if (ix.operand != iy.operand) {
                    return false;
                }
            } else if (x instanceof VarInsnNode vx && y instanceof VarInsnNode vy) {
                if (vx.var != vy.var) {
                    return false;
                }
            } else if (x instanceof IincInsnNode ix && y instanceof IincInsnNode iy) {
                if (ix.var != iy.var || ix.incr != iy.incr) {
                    return false;
                }
            } else if (x instanceof MultiANewArrayInsnNode mx && y instanceof MultiANewArrayInsnNode my) {
                if (!mx.desc.equals(my.desc) || mx.dims != my.dims) {
                    return false;
                }
            } else if (x instanceof InvokeDynamicInsnNode ix && y instanceof InvokeDynamicInsnNode iy) {
                if (!ix.name.equals(iy.name) || !ix.desc.equals(iy.desc)) {
                    return false;
                }
            } else if (x instanceof JumpInsnNode && y instanceof JumpInsnNode) {
                // Opcodes already matched; jump label positions are structural.
            }
        }
        return true;
    }

    private static List<AbstractInsnNode> realInsns(MethodNode mn) {
        List<AbstractInsnNode> list = new ArrayList<>();
        if (mn == null || mn.instructions == null) {
            return list;
        }
        for (AbstractInsnNode insn = mn.instructions.getFirst(); insn != null; insn = insn.getNext()) {
            if (insn.getOpcode() >= 0) {
                list.add(insn);
            }
        }
        return list;
    }
}
