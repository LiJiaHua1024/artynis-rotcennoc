import com.google.gson.*;
import cpw.mods.modlauncher.serviceapi.ILaunchPluginService;
import net.minecraftforge.coremod.CoreMod;
import net.minecraftforge.coremod.CoreModTracker;
import net.minecraftforge.coremod.api.ASMAPI;
import net.minecraftforge.eventbus.EventAccessTransformer;
import net.minecraftforge.fml.common.asm.CapabilityTokenSubclass;
import net.minecraftforge.fml.common.asm.ObjectHolderDefinalize;
import net.minecraftforge.fml.common.asm.RuntimeEnumExtender;
import net.minecraftforge.forgespi.coremod.ICoreModFile;
import org.objectweb.asm.*;
import org.objectweb.asm.commons.ClassRemapper;
import org.objectweb.asm.commons.Remapper;
import org.objectweb.asm.tree.*;
import org.objectweb.asm.tree.analysis.*;
import org.openjdk.nashorn.api.scripting.JSObject;
import org.openjdk.nashorn.api.scripting.NashornScriptEngineFactory;

import javax.script.Bindings;
import javax.script.ScriptEngine;
import java.io.*;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.regex.*;
import java.util.zip.*;

/**
 * Generates patches/manifest.json, patches/conflicts.json, and return-count analysis data
 * strictly from Forge 47.4.32 source patches, bytecode jars, access transformers, and
 * Modrinth Top 100 + Fabric API static Mixin scans.
 */
public final class ManifestGenerator {

    static final Path ROOT = Paths.get(System.getProperty("artynis.root", ".")).toAbsolutePath().normalize();
    static final Path CACHE = ROOT.resolve(".cache");
    static final Path MOJANG_MAP = CACHE.resolve("forge-client/libraries/net/minecraft/client/1.20.1-20230612.114412/client-1.20.1-20230612.114412-mappings.txt");
    static final Path MCP_CONFIG_ZIP = CACHE.resolve("downloads/mcp_config-1.20.1-20230612.114412.zip");
    static final Path INTERMEDIARY_JAR = CACHE.resolve("downloads/intermediary-1.20.1-v2.jar");
    static final Path VANILLA_SRG_CLIENT_JAR = CACHE.resolve("forge-client/libraries/net/minecraft/client/1.20.1-20230612.114412/client-1.20.1-20230612.114412-srg.jar");
    static final Path VANILLA_SRG_SERVER_JAR = CACHE.resolve("forge-server/libraries/net/minecraft/server/1.20.1-20230612.114412/server-1.20.1-20230612.114412-srg.jar");
    static final Path FORGE_PATCHED_JAR = CACHE.resolve("forge-client/libraries/net/minecraftforge/forge/1.20.1-47.4.32/forge-1.20.1-47.4.32-client.jar");
    static final Path FORGE_USERDEV_JAR = CACHE.resolve("downloads/forge-1.20.1-47.4.32-userdev.jar");
    static final Path FORGE_UNIVERSAL_JAR = CACHE.resolve("downloads/forge-1.20.1-47.4.32-universal.jar");
    static final Path EVENTBUS_JAR = CACHE.resolve("forge-client/libraries/net/minecraftforge/eventbus/6.2.33/eventbus-6.2.33.jar");
    static final Path MODRINTH_MANIFEST = CACHE.resolve("modrinth_top100.json");

    static final Path OUT_MANIFEST = ROOT.resolve("patches/manifest.json");
    static final Path OUT_CONFLICTS = ROOT.resolve("patches/conflicts.json");
    static final Path RUNTIME_CONFLICTS_IN = ROOT.resolve("patches/runtime_conflicts.json");
    static final Path OUT_ANALYSIS_DIR = CACHE.resolve("analysis");
    static final Path OUT_RETURN_CHANGES = OUT_ANALYSIS_DIR.resolve("return_count_changes.json");
    static final Path OUT_STATIC_OVERLAP = OUT_ANALYSIS_DIR.resolve("static_overlap.json");

    static final String V_UNAFFECTED = "unaffected";
    static final String V_BROKEN = "broken";
    static final String V_OVERWRITE = "overwrite";
    static final String V_UNKNOWN = "unknown";

    // Fabric Loader 0.20.1 GameTransformer entrypoint & branding patches (D16)
    record FabricLoaderPatch(String mojOwner, String srgName, String mojDesc, String patchName, String reason) {}

    static final List<FabricLoaderPatch> D16_LOADER_PATCHES = List.of(
            new FabricLoaderPatch(
                    "net/minecraft/client/Minecraft", "<init>", "(Lnet/minecraft/client/main/GameConfig;)V",
                    "fabric-loader:EntrypointPatch",
                    "D16: Fabric Loader EntrypointPatch injects Hooks.startClient into Minecraft.<init>"
            ),
            new FabricLoaderPatch(
                    "net/minecraft/server/Main", "main", "([Ljava/lang/String;)V",
                    "fabric-loader:EntrypointPatch",
                    "D16: Fabric Loader EntrypointPatch injects Hooks.startServer into server Main.main"
            ),
            new FabricLoaderPatch(
                    "net/minecraft/client/ClientBrandRetriever", "getClientModName", "()Ljava/lang/String;",
                    "fabric-loader:BrandingPatch",
                    "D16: Fabric Loader BrandingPatch rewrites ClientBrandRetriever.getClientModName"
            ),
            new FabricLoaderPatch(
                    "net/minecraft/server/MinecraftServer", "getServerModName", "()Ljava/lang/String;",
                    "fabric-loader:BrandingPatch",
                    "D16: Fabric Loader BrandingPatch rewrites MinecraftServer.getServerModName"
            )
    );

    // ==================== MAPPING INDEX ====================

    static final class MappingIndex {
        final Map<String, String> obfToMoj = new HashMap<>();
        final Map<String, String> mojToObf = new HashMap<>();
        final Map<String, String> obfToInter = new HashMap<>();
        final Map<String, String> interToObf = new HashMap<>();
        final Map<String, String> mojToInter = new HashMap<>();
        final Map<String, String> interToMoj = new HashMap<>();

        final Map<String, Map<String, String>> obfFieldToSrg = new HashMap<>();
        final Map<String, Map<String, String>> obfFieldToInter = new HashMap<>();
        final Map<String, Map<String, String>> mojSrgFieldToInter = new HashMap<>();
        final Map<String, Map<String, String>> mojSrgFieldToObf = new HashMap<>();

        final Map<String, Map<String, String>> obfMethodToSrg = new HashMap<>();
        final Map<String, Map<String, String>> obfMethodToInter = new HashMap<>();
        final Map<String, Map<String, String>> mojSrgMethodToInter = new HashMap<>();
        final Map<String, Map<String, String>> mojSrgMethodToObf = new HashMap<>();

        final Map<String, List<String>> mojParents = new HashMap<>();
        final Map<String, List<String>> interParents = new HashMap<>();

        void load() throws IOException {
            loadProguardMojang(MOJANG_MAP);
            loadTsrg(MCP_CONFIG_ZIP);
            loadTinyIntermediary(INTERMEDIARY_JAR);
            buildBridge();
        }

        private void loadProguardMojang(Path path) throws IOException {
            try (BufferedReader br = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
                String line;
                while ((line = br.readLine()) != null) {
                    if (line.isEmpty() || line.startsWith("#") || Character.isWhitespace(line.charAt(0))) continue;
                    int arrow = line.indexOf(" -> ");
                    if (arrow < 0 || !line.endsWith(":")) continue;
                    String moj = line.substring(0, arrow).trim().replace('.', '/');
                    String obf = line.substring(arrow + 4, line.length() - 1).trim().replace('.', '/');
                    obfToMoj.put(obf, moj);
                    mojToObf.put(moj, obf);
                }
            }
        }

        private void loadTsrg(Path zipPath) throws IOException {
            try (ZipFile zf = new ZipFile(zipPath.toFile())) {
                ZipEntry e = zf.getEntry("config/joined.tsrg");
                try (BufferedReader br = new BufferedReader(new InputStreamReader(zf.getInputStream(e), StandardCharsets.UTF_8))) {
                    br.readLine();
                    String curObfClass = null;
                    String line;
                    while ((line = br.readLine()) != null) {
                        if (line.isEmpty()) continue;
                        if (!line.startsWith("\t")) {
                            curObfClass = line.split(" ")[0];
                        } else if (!line.startsWith("\t\t") && curObfClass != null) {
                            String[] parts = line.substring(1).split(" ");
                            if (parts.length == 3) {
                                obfFieldToSrg.computeIfAbsent(curObfClass, k -> new HashMap<>()).put(parts[0], parts[1]);
                            } else if (parts.length == 4 && parts[1].startsWith("(")) {
                                obfMethodToSrg.computeIfAbsent(curObfClass, k -> new HashMap<>()).put(parts[0] + parts[1], parts[2]);
                            }
                        }
                    }
                }
            }
        }

        private void loadTinyIntermediary(Path jarPath) throws IOException {
            try (ZipFile zf = new ZipFile(jarPath.toFile())) {
                ZipEntry e = zf.getEntry("mappings/mappings.tiny");
                try (BufferedReader br = new BufferedReader(new InputStreamReader(zf.getInputStream(e), StandardCharsets.UTF_8))) {
                    br.readLine();
                    String curObfClass = null;
                    String line;
                    while ((line = br.readLine()) != null) {
                        if (line.isEmpty()) continue;
                        if (line.startsWith("c\t")) {
                            String[] parts = line.split("\t");
                            curObfClass = parts[1];
                            obfToInter.put(curObfClass, parts[2]);
                            interToObf.put(parts[2], curObfClass);
                        } else if (line.startsWith("\tf\t") && curObfClass != null) {
                            String[] parts = line.split("\t");
                            obfFieldToInter.computeIfAbsent(curObfClass, k -> new HashMap<>()).put(parts[3], parts[4]);
                        } else if (line.startsWith("\tm\t") && curObfClass != null) {
                            String[] parts = line.split("\t");
                            obfMethodToInter.computeIfAbsent(curObfClass, k -> new HashMap<>()).put(parts[3] + parts[2], parts[4]);
                        }
                    }
                }
            }
        }

        private void buildBridge() {
            for (Map.Entry<String, String> e : obfToMoj.entrySet()) {
                String inter = obfToInter.get(e.getKey());
                if (inter != null) {
                    mojToInter.put(e.getValue(), inter);
                    interToMoj.put(inter, e.getValue());
                }
            }
            for (Map.Entry<String, Map<String, String>> ce : obfFieldToSrg.entrySet()) {
                String obfClass = ce.getKey();
                String mojClass = obfToMoj.getOrDefault(obfClass, obfClass);
                Map<String, String> target = mojSrgFieldToObf.computeIfAbsent(mojClass, k -> new HashMap<>());
                for (Map.Entry<String, String> fe : ce.getValue().entrySet()) {
                    target.put(fe.getValue(), fe.getKey());
                }
            }
            for (Map.Entry<String, Map<String, String>> ce : obfFieldToInter.entrySet()) {
                String obfClass = ce.getKey();
                String mojClass = obfToMoj.getOrDefault(obfClass, obfClass);
                Map<String, String> srgFields = obfFieldToSrg.getOrDefault(obfClass, Collections.emptyMap());
                Map<String, String> target = mojSrgFieldToInter.computeIfAbsent(mojClass, k -> new HashMap<>());
                for (Map.Entry<String, String> fe : ce.getValue().entrySet()) {
                    target.put(srgFields.getOrDefault(fe.getKey(), fe.getKey()), fe.getValue());
                }
            }
            Remapper obfToMojRemapper = new Remapper() {
                @Override public String map(String internalName) { return obfToMoj.getOrDefault(internalName, internalName); }
            };
            for (Map.Entry<String, Map<String, String>> ce : obfMethodToSrg.entrySet()) {
                String obfClass = ce.getKey();
                String mojClass = obfToMoj.getOrDefault(obfClass, obfClass);
                Map<String, String> target = mojSrgMethodToObf.computeIfAbsent(mojClass, k -> new HashMap<>());
                for (Map.Entry<String, String> me : ce.getValue().entrySet()) {
                    String obfKey = me.getKey();
                    int paren = obfKey.indexOf('(');
                    String obfName = obfKey.substring(0, paren);
                    String obfDesc = obfKey.substring(paren);
                    String mojDesc = obfToMojRemapper.mapMethodDesc(obfDesc);
                    target.put(me.getValue() + mojDesc, obfName);
                }
            }
            for (Map.Entry<String, Map<String, String>> ce : obfMethodToInter.entrySet()) {
                String obfClass = ce.getKey();
                String mojClass = obfToMoj.getOrDefault(obfClass, obfClass);
                Map<String, String> srgMethods = obfMethodToSrg.getOrDefault(obfClass, Collections.emptyMap());
                Map<String, String> target = mojSrgMethodToInter.computeIfAbsent(mojClass, k -> new HashMap<>());
                for (Map.Entry<String, String> me : ce.getValue().entrySet()) {
                    String obfKey = me.getKey();
                    int paren = obfKey.indexOf('(');
                    String obfName = obfKey.substring(0, paren);
                    String obfDesc = obfKey.substring(paren);
                    String srgName = srgMethods.getOrDefault(obfKey, obfName);
                    String mojDesc = obfToMojRemapper.mapMethodDesc(obfDesc);
                    target.put(srgName + mojDesc, me.getValue());
                }
            }
        }

        void loadHierarchyFromJar(Path jarPath) throws IOException {
            if (!Files.exists(jarPath)) return;
            try (ZipFile zf = new ZipFile(jarPath.toFile())) {
                Enumeration<? extends ZipEntry> en = zf.entries();
                while (en.hasMoreElements()) {
                    ZipEntry ze = en.nextElement();
                    if (!ze.getName().endsWith(".class")) continue;
                    try (InputStream is = zf.getInputStream(ze)) {
                        ClassReader cr = new ClassReader(is);
                        String name = cr.getClassName();
                        List<String> parents = new ArrayList<>();
                        if (cr.getSuperName() != null) parents.add(cr.getSuperName());
                        if (cr.getInterfaces() != null) parents.addAll(Arrays.asList(cr.getInterfaces()));
                        mojParents.putIfAbsent(name, parents);

                        String interName = mapClass(name);
                        List<String> ip = new ArrayList<>();
                        for (String p : parents) ip.add(mapClass(p));
                        interParents.putIfAbsent(interName, ip);
                    }
                }
            }
        }

        String mapClass(String moj) {
            if (moj == null) return null;
            String direct = mojToInter.get(moj);
            if (direct != null) return direct;
            // Handle Forge-added inner classes whose outer class is mapped (avoid collision with existing vanilla Intermediary inner classes like Util$3/Util$4 -> class_156$3/class_156$4)
            int dollar = moj.lastIndexOf('$');
            while (dollar > 0) {
                String outer = moj.substring(0, dollar);
                String mappedOuter = mojToInter.get(outer);
                if (mappedOuter != null) {
                    String suffix = moj.substring(dollar);
                    String candidate = mappedOuter + suffix;
                    if (interToMoj.containsKey(candidate)) {
                        return mappedOuter + "$artynisForge" + suffix;
                    }
                    return candidate;
                }
                dollar = moj.lastIndexOf('$', dollar - 1);
            }
            return moj;
        }

        String resolveSrgMethodToInter(String mojOwner, String srgName, String mojDesc) {
            if ("<init>".equals(srgName) || "<clinit>".equals(srgName)) return srgName;
            String key = srgName + mojDesc;
            Deque<String> q = new ArrayDeque<>();
            Set<String> seen = new HashSet<>();
            q.add(mojOwner);
            while (!q.isEmpty()) {
                String cur = q.poll();
                if (!seen.add(cur)) continue;
                Map<String, String> m = mojSrgMethodToInter.get(cur);
                if (m != null && m.containsKey(key)) return m.get(key);
                List<String> ps = mojParents.get(cur);
                if (ps != null) q.addAll(ps);
            }
            q.clear();
            seen.clear();
            q.add(mojOwner);
            while (!q.isEmpty()) {
                String cur = q.poll();
                if (!seen.add(cur)) continue;
                Map<String, String> m = mojSrgMethodToObf.get(cur);
                if (m != null && m.containsKey(key)) return m.get(key);
                List<String> ps = mojParents.get(cur);
                if (ps != null) q.addAll(ps);
            }
            return srgName;
        }

        String resolveSrgFieldToInter(String mojOwner, String srgName) {
            Deque<String> q = new ArrayDeque<>();
            Set<String> seen = new HashSet<>();
            q.add(mojOwner);
            while (!q.isEmpty()) {
                String cur = q.poll();
                if (!seen.add(cur)) continue;
                Map<String, String> m = mojSrgFieldToInter.get(cur);
                if (m != null && m.containsKey(srgName)) return m.get(srgName);
                List<String> ps = mojParents.get(cur);
                if (ps != null) q.addAll(ps);
            }
            q.clear();
            seen.clear();
            q.add(mojOwner);
            while (!q.isEmpty()) {
                String cur = q.poll();
                if (!seen.add(cur)) continue;
                Map<String, String> m = mojSrgFieldToObf.get(cur);
                if (m != null && m.containsKey(srgName)) return m.get(srgName);
                List<String> ps = mojParents.get(cur);
                if (ps != null) q.addAll(ps);
            }
            return srgName;
        }

        Remapper createSrgToInterRemapper() {
            return new Remapper() {
                @Override public String map(String internalName) { return mapClass(internalName); }
                @Override public String mapMethodName(String owner, String name, String desc) { return resolveSrgMethodToInter(owner, name, desc); }
                @Override public String mapFieldName(String owner, String name, String desc) { return resolveSrgFieldToInter(owner, name); }
            };
        }
    }

    // ==================== DATA STRUCTURES ====================

    static final class HunkOwner {
        final String kind; // modified_method, added_method, added_field, changed_field, super_change, added_interface, added_class, class_header_or_access, source_only
        final String ref;
        final String detail;

        HunkOwner(String kind, String ref, String detail) {
            this.kind = kind;
            this.ref = ref;
            this.detail = detail;
        }

        @Override public boolean equals(Object o) {
            if (!(o instanceof HunkOwner h)) return false;
            return Objects.equals(kind, h.kind) && Objects.equals(ref, h.ref);
        }

        @Override public int hashCode() { return Objects.hash(kind, ref); }
    }

    static final class HunkRecord {
        final String id;
        final String patchFile;
        final int hunkIndex;
        final int oldStart, oldCount, newStart, newCount;
        final boolean addOnly;
        final LinkedHashSet<HunkOwner> owners = new LinkedHashSet<>();

        HunkRecord(String patchFile, int hunkIndex, int oldStart, int oldCount, int newStart, int newCount, boolean addOnly) {
            this.id = patchFile + "#" + hunkIndex;
            this.patchFile = patchFile;
            this.hunkIndex = hunkIndex;
            this.oldStart = oldStart;
            this.oldCount = oldCount;
            this.newStart = newStart;
            this.newCount = newCount;
            this.addOnly = addOnly;
        }
    }

    static final class MethodRecord {
        final String mojOwner;
        final String interOwner;
        final String srgName;
        final String interName;
        final String mojDesc;
        final String interDesc;
        final String kind; // normal, init, clinit, synthetic
        final boolean isAdded; // true -> Forge added method; false -> modified vanilla method
        final LinkedHashSet<String> hunkIds = new LinkedHashSet<>();
        final LinkedHashSet<String> coremodIds = new LinkedHashSet<>();
        String source = "patch"; // "patch", "coremod", "patch+coremod"
        String action; // "replace", "add", "conflict"
        int vanillaReturnCount = -1;
        int forgeReturnCount = -1;

        MethodRecord(String mojOwner, String interOwner, String srgName, String interName, String mojDesc, String interDesc, String kind, boolean isAdded) {
            this.mojOwner = mojOwner;
            this.interOwner = interOwner;
            this.srgName = srgName;
            this.interName = interName;
            this.mojDesc = mojDesc;
            this.interDesc = interDesc;
            this.kind = kind;
            this.isAdded = isAdded;
            this.action = isAdded ? "add" : "replace";
        }

        String interKey() { return interOwner + "#" + interName + interDesc; }
        String mojKey() { return mojOwner + "#" + srgName + mojDesc; }
    }

    static final class FieldRecord {
        final String mojOwner;
        final String interOwner;
        final String srgName;
        final String interName;
        final String vanillaDescInter; // null if added
        final String forgeDescMoj;
        final String forgeDescInter;
        final int access;
        final boolean isAdded;
        String action; // "add", "replace", "conflict"
        final LinkedHashSet<String> hunkIds = new LinkedHashSet<>();

        FieldRecord(String mojOwner, String interOwner, String srgName, String interName,
                    String vanillaDescInter, String forgeDescMoj, String forgeDescInter, int access, boolean isAdded) {
            this.mojOwner = mojOwner;
            this.interOwner = interOwner;
            this.srgName = srgName;
            this.interName = interName;
            this.vanillaDescInter = vanillaDescInter;
            this.forgeDescMoj = forgeDescMoj;
            this.forgeDescInter = forgeDescInter;
            this.access = access;
            this.isAdded = isAdded;
            this.action = isAdded ? "add" : "replace";
        }
    }

    static final class ClassRecord {
        final String moj;
        final String inter;
        String superVanillaInter;
        String superForgeMoj;
        String superForgeInter;
        final LinkedHashSet<String> superHunkIds = new LinkedHashSet<>();
        boolean accessChanged = false;
        int forgeAccess = 0;
        boolean signatureChanged = false;
        final Map<String, LinkedHashSet<String>> addedInterfaces = new LinkedHashMap<>(); // moj -> hunkIds
        final Map<String, FieldRecord> addedFields = new LinkedHashMap<>(); // name+desc -> rec
        final Map<String, FieldRecord> changedFields = new LinkedHashMap<>(); // srgName -> rec
        final Map<String, MethodRecord> methods = new LinkedHashMap<>(); // srgName+mojDesc -> rec
        final LinkedHashSet<String> removedVanillaMethodsForChangedFields = new LinkedHashSet<>();
        final Map<String, WidenedMemberRecord> widenedMethods = new LinkedHashMap<>();
        final Map<String, WidenedMemberRecord> widenedFields = new LinkedHashMap<>();

        ClassRecord(String moj, String inter) {
            this.moj = moj;
            this.inter = inter;
        }
    }

    static final class WidenedMemberRecord {
        final String srg;
        final String inter;
        final String descMoj;
        final String descInter;
        final int forgeAccess;

        WidenedMemberRecord(String srg, String inter, String descMoj, String descInter, int forgeAccess) {
            this.srg = srg; this.inter = inter; this.descMoj = descMoj; this.descInter = descInter; this.forgeAccess = forgeAccess;
        }
    }

    static final class AddedClassRecord {
        final String moj;
        final String inter;
        final String patchFile;
        final LinkedHashSet<String> hunkIds = new LinkedHashSet<>();

        AddedClassRecord(String moj, String inter, String patchFile) {
            this.moj = moj;
            this.inter = inter;
            this.patchFile = patchFile;
        }
    }

    static final class AtRecord {
        final String raw;
        final String modifier;
        final String mojClass;
        final String interClass;
        final String memberKind; // class, field, method
        final String srgMember;
        final String interMember;
        final String mojDesc;
        final String interDesc;

        AtRecord(String raw, String modifier, String mojClass, String interClass, String memberKind,
                 String srgMember, String interMember, String mojDesc, String interDesc) {
            this.raw = raw;
            this.modifier = modifier;
            this.mojClass = mojClass;
            this.interClass = interClass;
            this.memberKind = memberKind;
            this.srgMember = srgMember;
            this.interMember = interMember;
            this.mojDesc = mojDesc;
            this.interDesc = interDesc;
        }
    }

    static final class ConflictSource {
        final String mod;
        final boolean renderMod;
        final String source; // static_analysis, static_unknown, d16_loader, field_coupling, runtime_audit
        final String annotation;
        final String injectionPoint;
        final String reason;

        ConflictSource(String mod, boolean renderMod, String source, String annotation, String injectionPoint, String reason) {
            this.mod = mod;
            this.renderMod = renderMod;
            this.source = source;
            this.annotation = annotation;
            this.injectionPoint = injectionPoint;
            this.reason = reason;
        }
    }

    static final class ConflictEntry {
        final String mojOwner;
        final String interOwner;
        final String srgName;
        final String interName;
        final String mojDesc;
        final String interDesc;
        final List<ConflictSource> sources = new ArrayList<>();
        boolean renderOnly;
        boolean hasRenderConflict;
        boolean active;

        ConflictEntry(String mojOwner, String interOwner, String srgName, String interName, String mojDesc, String interDesc) {
            this.mojOwner = mojOwner;
            this.interOwner = interOwner;
            this.srgName = srgName;
            this.interName = interName;
            this.mojDesc = mojDesc;
            this.interDesc = interDesc;
        }

        String interKey() { return interOwner + "#" + interName + interDesc; }
    }

    // ==================== JAR & CLASS HELPERS ====================

    static Map<String, byte[]> loadClassBytes(Path... jars) throws IOException {
        Map<String, byte[]> map = new HashMap<>();
        for (Path jar : jars) {
            if (!Files.exists(jar)) continue;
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

    static ClassNode readClassNode(byte[] bytes) {
        ClassNode cn = new ClassNode();
        new ClassReader(bytes).accept(cn, 0);
        return cn;
    }

    static ClassNode remapClassNode(byte[] bytes, Remapper remapper) {
        ClassNode cn = new ClassNode();
        new ClassReader(bytes).accept(new ClassRemapper(cn, remapper), 0);
        return cn;
    }

    static MethodNode findMethod(ClassNode cn, String name, String desc) {
        for (MethodNode mn : cn.methods) {
            if (mn.name.equals(name) && mn.desc.equals(desc)) return mn;
        }
        return null;
    }

    static int countReturnInsns(MethodNode mn) {
        if (mn == null || mn.instructions == null) return 0;
        int c = 0;
        for (AbstractInsnNode insn = mn.instructions.getFirst(); insn != null; insn = insn.getNext()) {
            int op = insn.getOpcode();
            if (op >= Opcodes.IRETURN && op <= Opcodes.RETURN) c++;
        }
        return c;
    }

    static String methodKind(MethodNode mn) {
        if ("<init>".equals(mn.name)) return "init";
        if ("<clinit>".equals(mn.name)) return "clinit";
        if ((mn.access & Opcodes.ACC_SYNTHETIC) != 0 || mn.name.startsWith("lambda$") || mn.name.startsWith("access$")) return "synthetic";
        return "normal";
    }

    static boolean isAnonymousClassName(String internalName) {
        int d = internalName.lastIndexOf('$');
        if (d < 0 || d == internalName.length() - 1) return false;
        for (int i = d + 1; i < internalName.length(); i++) {
            if (!Character.isDigit(internalName.charAt(i))) return false;
        }
        return true;
    }

    static final class MethodSpan {
        final String mojClass;
        final MethodNode mn;
        final int minLine;
        final int maxLine;
        final Set<Integer> lines;

        MethodSpan(String mojClass, MethodNode mn, int minLine, int maxLine, Set<Integer> lines) {
            this.mojClass = mojClass;
            this.mn = mn;
            this.minLine = minLine;
            this.maxLine = maxLine;
            this.lines = lines;
        }

        int spanSize() { return maxLine - minLine; }
    }

    static final Pattern HUNK_HEADER = Pattern.compile("^@@ -(\\d+)(?:,(\\d+))? \\+(\\d+)(?:,(\\d+))? @@.*");
    static final Pattern JAVA_IDENT_CALL = Pattern.compile("\\b([a-zA-Z_$][a-zA-Z0-9_$]*)\\s*\\(");
    static final Pattern JAVA_FIELD_DECL = Pattern.compile("\\b([a-zA-Z_$][a-zA-Z0-9_$]*)\\s*(?:=|;)");
    static final Pattern CLASS_HEADER_LINE = Pattern.compile("\\b(class|interface|enum|record)\\s+([A-Za-z0-9_$]+)");

    // ==================== STEP 1: EXTRACT ALL 662 PATCHES, 1,938 HUNKS & STRUCTURAL DIFFS ====================

    static final class ExtractionData {
        int patchFiles = 0;
        final List<HunkRecord> hunks = new ArrayList<>();
        final Map<String, AddedClassRecord> addedClasses = new LinkedHashMap<>();
        final Map<String, ClassRecord> classes = new LinkedHashMap<>();
        final Map<String, MethodRecord> modifiedVanillaMethodsByInter = new LinkedHashMap<>();
        final List<AtRecord> accessTransformers = new ArrayList<>();
        // D17 launch-time transforms dynamically discovered from Forge jars
        final List<CoreModManifestRecord> coremods = new ArrayList<>();
        final List<EnumExtenderManifestRecord> runtimeEnumExtenders = new ArrayList<>();
        final List<ObjectHolderManifestRecord> objectHolderDefinalizes = new ArrayList<>();
        final List<CapabilityTokenManifestRecord> capabilityTokenSubclasses = new ArrayList<>();
        final List<String> eventAccessTransformerClasses = new ArrayList<>();
        final List<String> eventSubclassTransformerClasses = new ArrayList<>();
        final Map<String, ClassNode> postCoreModForgeSrgNodes = new HashMap<>();
        final Map<String, ClassNode> postCoreModVanillaSrgNodes = new HashMap<>();
    }

    static final class CoreModTargetRecord {
        final String moj;
        final String inter;
        final boolean presentInMc;
        final LinkedHashSet<String> methods = new LinkedHashSet<>();
        CoreModTargetRecord(String moj, String inter, boolean presentInMc) {
            this.moj = moj; this.inter = inter; this.presentInMc = presentInMc;
        }
    }

    static final class CoreModManifestRecord {
        final String id;
        final String script;
        final List<CoreModTargetRecord> targets = new ArrayList<>();
        CoreModManifestRecord(String id, String script) { this.id = id; this.script = script; }
    }

    static final class EnumExtenderManifestRecord {
        final String moj;
        final String inter;
        final List<String> createMethods;
        EnumExtenderManifestRecord(String moj, String inter, List<String> createMethods) {
            this.moj = moj; this.inter = inter; this.createMethods = createMethods;
        }
    }

    static final class ObjectHolderManifestRecord {
        final String moj;
        final String inter;
        final String scope; // "vanilla" or "forge"
        final int fieldCount;
        ObjectHolderManifestRecord(String moj, String inter, String scope, int fieldCount) {
            this.moj = moj; this.inter = inter; this.scope = scope; this.fieldCount = fieldCount;
        }
    }

    static final class CapabilityTokenManifestRecord {
        final String moj;
        final String inter;
        CapabilityTokenManifestRecord(String moj, String inter) { this.moj = moj; this.inter = inter; }
    }

    static ExtractionData extractAll(
            MappingIndex mappings,
            Remapper srgToInter,
            Map<String, byte[]> vanillaBytes,
            Map<String, byte[]> forgeBytes
    ) throws IOException {
        ExtractionData data = new ExtractionData();

        // Group forge classes by top-level class name
        Map<String, List<String>> forgeByTop = new HashMap<>();
        for (String cls : forgeBytes.keySet()) {
            int dollar = cls.indexOf('$');
            String top = dollar >= 0 ? cls.substring(0, dollar) : cls;
            forgeByTop.computeIfAbsent(top, k -> new ArrayList<>()).add(cls);
        }
        for (List<String> list : forgeByTop.values()) Collections.sort(list);

        // Pre-parse all Forge/Vanilla nodes in families covered by patches
        try (ZipFile zf = new ZipFile(FORGE_USERDEV_JAR.toFile())) {
            // 1) Access Transformers (ats/accesstransformer.cfg)
            ZipEntry atEntry = zf.getEntry("ats/accesstransformer.cfg");
            if (atEntry == null) throw new IllegalStateException("Missing ats/accesstransformer.cfg in userdev jar");
            String atText = new String(zf.getInputStream(atEntry).readAllBytes(), StandardCharsets.UTF_8);
            for (String rawLine : atText.split("\r?\n")) {
                String clean = rawLine.contains("#") ? rawLine.substring(0, rawLine.indexOf('#')) : rawLine;
                clean = clean.trim();
                if (clean.isEmpty()) continue;
                String[] parts = clean.split("\\s+");
                String modifier = parts[0];
                String mojClass = parts[1].replace('.', '/');
                String interClass = mappings.mapClass(mojClass);
                if (parts.length == 2) {
                    data.accessTransformers.add(new AtRecord(clean, modifier, mojClass, interClass, "class", null, null, null, null));
                } else {
                    String member = parts[2];
                    int paren = member.indexOf('(');
                    if (paren >= 0) {
                        String srgName = member.substring(0, paren);
                        String mojDesc = member.substring(paren);
                        String interName = srgToInter.mapMethodName(mojClass, srgName, mojDesc);
                        String interDesc = srgToInter.mapMethodDesc(mojDesc);
                        data.accessTransformers.add(new AtRecord(clean, modifier, mojClass, interClass, "method", srgName, interName, mojDesc, interDesc));
                    } else {
                        String interName = srgToInter.mapFieldName(mojClass, member, "");
                        data.accessTransformers.add(new AtRecord(clean, modifier, mojClass, interClass, "field", member, interName, null, null));
                    }
                }
            }

            // 2) All 662 .java.patch files
            List<ZipEntry> patchEntries = new ArrayList<>();
            Enumeration<? extends ZipEntry> en = zf.entries();
            while (en.hasMoreElements()) {
                ZipEntry ze = en.nextElement();
                if (ze.getName().startsWith("patches/") && ze.getName().endsWith(".java.patch")) {
                    patchEntries.add(ze);
                }
            }
            patchEntries.sort(Comparator.comparing(ZipEntry::getName));

            for (ZipEntry ze : patchEntries) {
                data.patchFiles++;
                String patchPath = ze.getName();
                String rel = patchPath.substring("patches/".length());
                String topClass = rel.substring(0, rel.length() - ".java.patch".length());
                String text = new String(zf.getInputStream(ze).readAllBytes(), StandardCharsets.UTF_8);

                List<String> family = forgeByTop.getOrDefault(topClass, Collections.emptyList());
                List<MethodSpan> forgeSpans = new ArrayList<>();
                Map<String, ClassNode> vanillaNodes = new LinkedHashMap<>();
                Map<String, ClassNode> forgeNodes = new LinkedHashMap<>();
                Map<String, Set<String>> addedMethodsByCls = new HashMap<>();
                Map<String, Map<String, FieldNode>> addedFieldsByCls = new HashMap<>();
                Map<String, Map<String, FieldNode>> changedFieldsByCls = new HashMap<>();
                Map<String, Set<String>> addedIfacesByCls = new HashMap<>();
                Set<String> superChangedClasses = new LinkedHashSet<>();

                for (String cls : family) {
                    ClassNode fcn = readClassNode(forgeBytes.get(cls));
                    forgeNodes.put(cls, fcn);
                    byte[] vb = vanillaBytes.get(cls);
                    if (vb == null) {
                        data.addedClasses.computeIfAbsent(cls, c -> new AddedClassRecord(c, mappings.mapClass(c), patchPath));
                        continue;
                    }
                    ClassNode vcn = readClassNode(vb);
                    vanillaNodes.put(cls, vcn);

                    // True superclass changes (ignore anonymous class compiler renumbering like RealmsNotificationsScreen$1/$3)
                    if (!Objects.equals(vcn.superName, fcn.superName) && !isAnonymousClassName(cls)) {
                        superChangedClasses.add(cls);
                        ClassRecord cr = data.classes.computeIfAbsent(cls, c -> new ClassRecord(c, mappings.mapClass(c)));
                        cr.superVanillaInter = mappings.mapClass(vcn.superName);
                        cr.superForgeMoj = fcn.superName;
                        cr.superForgeInter = mappings.mapClass(fcn.superName);
                    }

                    // Added interfaces (preserve vanilla interfaces, only record Forge additions)
                    if (!isAnonymousClassName(cls)) {
                        Set<String> vIf = new HashSet<>(vcn.interfaces);
                        for (String iface : fcn.interfaces) {
                            if (!vIf.contains(iface)) {
                                addedIfacesByCls.computeIfAbsent(cls, k -> new LinkedHashSet<>()).add(iface);
                                ClassRecord cr = data.classes.computeIfAbsent(cls, c -> new ClassRecord(c, mappings.mapClass(c)));
                                cr.addedInterfaces.computeIfAbsent(iface, k -> new LinkedHashSet<>());
                            }
                        }
                        if (vcn.access != fcn.access) {
                            ClassRecord cr = data.classes.computeIfAbsent(cls, c -> new ClassRecord(c, mappings.mapClass(c)));
                            cr.accessChanged = true;
                            cr.forgeAccess = fcn.access;
                        }
                        if (!Objects.equals(vcn.signature, fcn.signature)) {
                            ClassRecord cr = data.classes.computeIfAbsent(cls, c -> new ClassRecord(c, mappings.mapClass(c)));
                            cr.signatureChanged = true;
                        }
                    }

                    // Fields diff (skip synthetic captured val$/this$ fields on anonymous classes)
                    Map<String, FieldNode> vFields = new HashMap<>();
                    for (FieldNode fn : vcn.fields) vFields.put(fn.name, fn);
                    for (FieldNode ffn : fcn.fields) {
                        FieldNode vfn = vFields.get(ffn.name);
                        if (vfn == null) {
                            if ((ffn.access & Opcodes.ACC_SYNTHETIC) != 0 && isAnonymousClassName(cls)) continue;
                            addedFieldsByCls.computeIfAbsent(cls, k -> new LinkedHashMap<>()).put(ffn.name, ffn);
                            ClassRecord cr = data.classes.computeIfAbsent(cls, c -> new ClassRecord(c, mappings.mapClass(c)));
                            String fInterName = srgToInter.mapFieldName(cls, ffn.name, ffn.desc);
                            String fInterDesc = srgToInter.mapDesc(ffn.desc);
                            cr.addedFields.putIfAbsent(ffn.name + ":" + ffn.desc,
                                    new FieldRecord(cls, cr.inter, ffn.name, fInterName, null, ffn.desc, fInterDesc, ffn.access, true));
                        } else if (!vfn.desc.equals(ffn.desc)) {
                            changedFieldsByCls.computeIfAbsent(cls, k -> new LinkedHashMap<>()).put(ffn.name, ffn);
                            ClassRecord cr = data.classes.computeIfAbsent(cls, c -> new ClassRecord(c, mappings.mapClass(c)));
                            String fInterName = srgToInter.mapFieldName(cls, ffn.name, ffn.desc);
                            String vInterDesc = srgToInter.mapDesc(vfn.desc);
                            String fInterDesc = srgToInter.mapDesc(ffn.desc);
                            cr.changedFields.putIfAbsent(ffn.name,
                                    new FieldRecord(cls, cr.inter, ffn.name, fInterName, vInterDesc, ffn.desc, fInterDesc, ffn.access, false));
                        }
                    }

                    // Methods inventory & spans
                    Map<String, MethodNode> vMethods = new HashMap<>();
                    for (MethodNode mn : vcn.methods) vMethods.put(mn.name + mn.desc, mn);
                    for (MethodNode fmn : fcn.methods) {
                        String sig = fmn.name + fmn.desc;
                        if (!vMethods.containsKey(sig)) {
                            addedMethodsByCls.computeIfAbsent(cls, k -> new LinkedHashSet<>()).add(sig);
                        }
                        Set<Integer> lineSet = new HashSet<>();
                        int minL = Integer.MAX_VALUE;
                        int maxL = Integer.MIN_VALUE;
                        for (AbstractInsnNode insn = fmn.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                            if (insn instanceof LineNumberNode lnn) {
                                lineSet.add(lnn.line);
                                if (lnn.line < minL) minL = lnn.line;
                                if (lnn.line > maxL) maxL = lnn.line;
                            }
                        }
                        if (!lineSet.isEmpty()) {
                            forgeSpans.add(new MethodSpan(cls, fmn, minL, maxL, lineSet));
                        }
                    }
                }

                // Also collect spans from Forge-added classes so hunks inside added classes attribute directly to them
                for (String cls : family) {
                    if (!vanillaNodes.containsKey(cls) && forgeNodes.containsKey(cls)) {
                        ClassNode fcn = forgeNodes.get(cls);
                        for (MethodNode fmn : fcn.methods) {
                            Set<Integer> lineSet = new HashSet<>();
                            int minL = Integer.MAX_VALUE;
                            int maxL = Integer.MIN_VALUE;
                            for (AbstractInsnNode insn = fmn.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                                if (insn instanceof LineNumberNode lnn) {
                                    lineSet.add(lnn.line);
                                    if (lnn.line < minL) minL = lnn.line;
                                    if (lnn.line > maxL) maxL = lnn.line;
                                }
                            }
                            if (!lineSet.isEmpty()) {
                                forgeSpans.add(new MethodSpan(cls, fmn, minL, maxL, lineSet));
                            }
                        }
                    }
                }

                // Detect if any anonymous class in this family was renumbered vs vanilla (e.g. RealmsNotificationsScreen$1/$3)
                boolean hasRenumberedAnon = false;
                for (String cls : family) {
                    if (isAnonymousClassName(cls) && vanillaNodes.containsKey(cls) && forgeNodes.containsKey(cls)) {
                        if (!Objects.equals(vanillaNodes.get(cls).superName, forgeNodes.get(cls).superName)) {
                            hasRenumberedAnon = true;
                            break;
                        }
                    }
                }

                // Parse every hunk in this patch file
                int delta = 0;
                String[] lines = text.split("\r?\n", -1);
                int idx = 0;
                int hunkNo = 0;
                while (idx < lines.length) {
                    Matcher m = HUNK_HEADER.matcher(lines[idx]);
                    if (!m.matches()) {
                        idx++;
                        continue;
                    }
                    hunkNo++;
                    int oldStart = Integer.parseInt(m.group(1));
                    int oldCount = m.group(2) != null ? Integer.parseInt(m.group(2)) : 1;
                    int newStartHeader = Integer.parseInt(m.group(3));
                    int newCount = m.group(4) != null ? Integer.parseInt(m.group(4)) : 1;
                    int curNew = oldStart + delta;
                    boolean hasAdd = false, hasDel = false;
                    Set<Integer> changedNewLines = new LinkedHashSet<>();
                    List<String> addedTexts = new ArrayList<>();
                    List<String> deletedTexts = new ArrayList<>();
                    List<String> contextTexts = new ArrayList<>();

                    idx++;
                    while (idx < lines.length && !lines[idx].startsWith("@@ ") && !lines[idx].startsWith("--- ")) {
                        String l = lines[idx];
                        if (l.startsWith("+")) {
                            hasAdd = true;
                            changedNewLines.add(curNew);
                            addedTexts.add(l.substring(1));
                            curNew++;
                        } else if (l.startsWith("-")) {
                            hasDel = true;
                            changedNewLines.add(curNew);
                            if (curNew > 1) changedNewLines.add(curNew - 1);
                            deletedTexts.add(l.substring(1));
                        } else if (l.startsWith(" ")) {
                            contextTexts.add(l.substring(1));
                            curNew++;
                        } else if (l.startsWith("\\")) {
                            // no newline marker
                        } else if (l.isEmpty() && idx == lines.length - 1) {
                            break;
                        } else {
                            contextTexts.add(l);
                            curNew++;
                        }
                        idx++;
                    }
                    delta += (newCount - oldCount);
                    HunkRecord hr = new HunkRecord(patchPath, hunkNo, oldStart, oldCount, newStartHeader, newCount, hasAdd && !hasDel);
                    data.hunks.add(hr);

                    // If family has renumbered anonymous classes and this hunk only renames local/param identifiers (p_xxx_),
                    // mark as source_only so we never corrupt mismatched anonymous classes or outer ctors referencing them.
                    if (hasRenumberedAnon && isParamRenameOnlyHunk(deletedTexts, addedTexts)) {
                        hr.owners.add(new HunkOwner("source_only", "param_rename:" + mappings.mapClass(topClass),
                                "Parameter rename only in class with renumbered anonymous classes"));
                        continue;
                    }

                    // --- Attribute hunk ---
                    // A) LineNumberTable matching against methods in family (including added classes)
                    Set<String> matchedMethodKeys = new LinkedHashSet<>();
                    for (int ln : changedNewLines) {
                        List<MethodSpan> exact = new ArrayList<>();
                        List<MethodSpan> covering = new ArrayList<>();
                        for (MethodSpan sp : forgeSpans) {
                            if (sp.lines.contains(ln)) exact.add(sp);
                            else if (ln >= sp.minLine && ln <= sp.maxLine) covering.add(sp);
                        }
                        List<MethodSpan> chosen = !exact.isEmpty() ? exact : covering;
                        if (!chosen.isEmpty()) {
                            chosen.sort(Comparator.comparingInt(MethodSpan::spanSize));
                            int bestSpan = chosen.get(0).spanSize();
                            for (MethodSpan sp : chosen) {
                                // Include ALL exact line-table matches so a 1-line lambda never shadows its enclosing method
                                boolean keep = !exact.isEmpty() || sp.spanSize() <= bestSpan
                                        || "<init>".equals(sp.mn.name) || "<clinit>".equals(sp.mn.name);
                                if (keep) {
                                    if (!vanillaNodes.containsKey(sp.mojClass)) {
                                        // Inside Forge-added class
                                        AddedClassRecord acr = data.addedClasses.get(sp.mojClass);
                                        if (acr != null) {
                                            acr.hunkIds.add(hr.id);
                                            hr.owners.add(new HunkOwner("added_class", acr.inter, sp.mojClass));
                                        }
                                    } else {
                                        matchedMethodKeys.add(sp.mojClass + "#" + sp.mn.name + sp.mn.desc);
                                    }
                                }
                            }
                        }
                    }

                    // B) Check method signature/header changes 1-3 lines above minLine OR abstract/interface methods without LineNumberTable
                    List<String> allChanged = new ArrayList<>();
                    allChanged.addAll(addedTexts);
                    allChanged.addAll(deletedTexts);
                    if (matchedMethodKeys.isEmpty()) {
                        for (int ln : changedNewLines) {
                            for (MethodSpan sp : forgeSpans) {
                                if (ln >= sp.minLine - 3 && ln < sp.minLine) {
                                    for (String ct : allChanged) {
                                        if (ct.contains("(") && ct.contains(")") && !ct.contains("class ") && !ct.contains("import ")) {
                                            if (vanillaNodes.containsKey(sp.mojClass)) {
                                                matchedMethodKeys.add(sp.mojClass + "#" + sp.mn.name + sp.mn.desc);
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Also check abstract/interface methods (no LineNumberTable) whose name appears in changed lines
                    for (String cls : family) {
                        ClassNode fcn = forgeNodes.get(cls);
                        ClassNode vcn = vanillaNodes.get(cls);
                        if (fcn == null || vcn == null) continue;
                        for (MethodNode fmn : fcn.methods) {
                            if (fmn.instructions.size() > 0) continue; // has body (already covered by spans)
                            for (String ct : allChanged) {
                                if (ct.contains(fmn.name + "(") && !ct.trim().startsWith("import ")) {
                                    matchedMethodKeys.add(cls + "#" + fmn.name + fmn.desc);
                                }
                            }
                        }
                    }

                    // Record matched methods on ClassRecord and HunkRecord
                    for (String mk : matchedMethodKeys) {
                        int hash = mk.indexOf('#');
                        String cls = mk.substring(0, hash);
                        String sig = mk.substring(hash + 1);
                        // Skip RealmsNotificationsScreen$1/$3 parameter-rename-only anonymous swaps
                        if (isAnonymousClassName(cls) && !vanillaNodes.containsKey(cls)) continue;
                        ClassNode vcn = vanillaNodes.get(cls);
                        ClassNode fcn = forgeNodes.get(cls);
                        if (vcn == null || fcn == null) continue;
                        int paren = sig.indexOf('(');
                        String mName = sig.substring(0, paren);
                        String mDesc = sig.substring(paren);
                        MethodNode fmn = findMethod(fcn, mName, mDesc);
                        MethodNode vmn = findMethod(vcn, mName, mDesc);
                        if (fmn == null) continue;

                        // Check if this is a param-rename-only anonymous swap class (different superName in anon class)
                        if (isAnonymousClassName(cls) && !Objects.equals(vcn.superName, fcn.superName)) {
                            hr.owners.add(new HunkOwner("source_only", "param_rename_anon_class:" + cls, "Anonymous class renumbered with only parameter rename"));
                            continue;
                        }

                        ClassRecord cr = data.classes.computeIfAbsent(cls, c -> new ClassRecord(c, mappings.mapClass(c)));
                        boolean isAdded = (vmn == null);
                        MethodRecord mr = cr.methods.computeIfAbsent(sig, s -> {
                            String iName = srgToInter.mapMethodName(cls, mName, mDesc);
                            String iDesc = srgToInter.mapMethodDesc(mDesc);
                            MethodRecord r = new MethodRecord(cls, cr.inter, mName, iName, mDesc, iDesc, methodKind(fmn), isAdded);
                            if (!isAdded) {
                                r.vanillaReturnCount = countReturnInsns(vmn);
                                r.forgeReturnCount = countReturnInsns(fmn);
                            }
                            return r;
                        });
                        mr.hunkIds.add(hr.id);
                        if (!isAdded) {
                            data.modifiedVanillaMethodsByInter.putIfAbsent(mr.interKey(), mr);
                        }
                        hr.owners.add(new HunkOwner(isAdded ? "added_method" : "modified_method", mr.interKey(), cls + "#" + sig));
                    }

                    // C) Check class header changes (superclass / interfaces / added nested class / class declaration)
                    for (String ct : allChanged) {
                        String trimmed = ct.trim();
                        if (trimmed.isEmpty() || trimmed.startsWith("//") || trimmed.startsWith("*") || trimmed.startsWith("/*")) continue;
                        Matcher cm = CLASS_HEADER_LINE.matcher(trimmed);
                        if (cm.find()) {
                            String simpleName = cm.group(2);
                            for (String cls : family) {
                                String clsSimple = cls.contains("$") ? cls.substring(cls.lastIndexOf('$') + 1) : cls.substring(cls.lastIndexOf('/') + 1);
                                if (!clsSimple.equals(simpleName)) continue;
                                if (data.addedClasses.containsKey(cls)) {
                                    AddedClassRecord acr = data.addedClasses.get(cls);
                                    acr.hunkIds.add(hr.id);
                                    hr.owners.add(new HunkOwner("added_class", acr.inter, cls));
                                } else {
                                    ClassRecord cr = data.classes.get(cls);
                                    if (superChangedClasses.contains(cls) && cr != null) {
                                        cr.superHunkIds.add(hr.id);
                                        hr.owners.add(new HunkOwner("super_change", cr.inter, cr.superVanillaInter + " -> " + cr.superForgeInter));
                                    }
                                    if (addedIfacesByCls.containsKey(cls) && cr != null) {
                                        for (String iface : addedIfacesByCls.get(cls)) {
                                            String ifaceSimple = iface.contains("$") ? iface.substring(iface.lastIndexOf('$') + 1)
                                                    : (iface.contains("/") ? iface.substring(iface.lastIndexOf('/') + 1) : iface);
                                            if (trimmed.contains(ifaceSimple) || trimmed.contains(iface.replace('/', '.'))) {
                                                cr.addedInterfaces.get(iface).add(hr.id);
                                                hr.owners.add(new HunkOwner("added_interface", cr.inter + "->" + mappings.mapClass(iface), iface));
                                            }
                                        }
                                    }
                                    if (cr != null && (cr.accessChanged || cr.signatureChanged) && hr.owners.isEmpty()) {
                                        hr.owners.add(new HunkOwner("class_header_or_access", cr.inter, trimmed));
                                    }
                                }
                            }
                        }
                    }

                    // D) Check added/changed fields referenced in changed lines
                    for (String cls : family) {
                        ClassRecord cr = data.classes.get(cls);
                        if (cr == null) continue;
                        for (FieldRecord fr : cr.addedFields.values()) {
                            for (String ct : addedTexts) {
                                if (containsToken(ct, fr.srgName)) {
                                    fr.hunkIds.add(hr.id);
                                    hr.owners.add(new HunkOwner("added_field", cr.inter + "." + fr.interName + ":" + fr.forgeDescInter, cls + "." + fr.srgName));
                                    break;
                                }
                            }
                        }
                        for (FieldRecord fr : cr.changedFields.values()) {
                            for (String ct : allChanged) {
                                if (containsToken(ct, fr.srgName)) {
                                    fr.hunkIds.add(hr.id);
                                    hr.owners.add(new HunkOwner("changed_field", cr.inter + "." + fr.interName, cls + "." + fr.srgName));
                                    break;
                                }
                            }
                        }
                    }

                    // E) Check added methods declared in changed lines that had no LineNumberTable match (e.g. abstract/empty/default/delegate)
                    for (String cls : family) {
                        Set<String> addedSigs = addedMethodsByCls.get(cls);
                        if (addedSigs == null || addedSigs.isEmpty()) continue;
                        ClassNode fcn = forgeNodes.get(cls);
                        ClassNode vcn = vanillaNodes.get(cls);
                        if (fcn == null || vcn == null) continue;
                        if (isAnonymousClassName(cls) && !Objects.equals(vcn.superName, fcn.superName)) continue;
                        for (String sig : addedSigs) {
                            int paren = sig.indexOf('(');
                            String mName = sig.substring(0, paren);
                            if (mName.startsWith("lambda$") || mName.startsWith("access$")) continue;
                            String mDesc = sig.substring(paren);
                            String searchToken = "<init>".equals(mName)
                                    ? (cls.contains("$") ? cls.substring(cls.lastIndexOf('$') + 1) : cls.substring(cls.lastIndexOf('/') + 1))
                                    : mName;
                            for (String ct : addedTexts) {
                                if (ct.contains(searchToken + "(") && !ct.trim().startsWith("//") && !ct.trim().startsWith("*")) {
                                    MethodNode fmn = findMethod(fcn, mName, mDesc);
                                    if (fmn == null) continue;
                                    ClassRecord cr = data.classes.computeIfAbsent(cls, c -> new ClassRecord(c, mappings.mapClass(c)));
                                    MethodRecord mr = cr.methods.computeIfAbsent(sig, s -> {
                                        String iName = srgToInter.mapMethodName(cls, mName, mDesc);
                                        String iDesc = srgToInter.mapMethodDesc(mDesc);
                                        return new MethodRecord(cls, cr.inter, mName, iName, mDesc, iDesc, methodKind(fmn), true);
                                    });
                                    mr.hunkIds.add(hr.id);
                                    hr.owners.add(new HunkOwner("added_method", mr.interKey(), cls + "#" + sig));
                                    break;
                                }
                            }
                        }
                    }

                    // F) If still unattributed, classify exact reason (imports, comments, annotations, visibility-only, or class-level header)
                    if (hr.owners.isEmpty()) {
                        classifyRemainingHunk(hr, topClass, family, addedTexts, deletedTexts, contextTexts, data, mappings, vanillaNodes, forgeNodes, srgToInter);
                    }
                }

                // G) Post-pass on family: ensure structural cascades are included in ClassRecord.methods
                for (String cls : family) {
                    ClassNode vcn = vanillaNodes.get(cls);
                    ClassNode fcn = forgeNodes.get(cls);
                    if (vcn == null || fcn == null) continue;
                    ClassRecord cr = data.classes.get(cls);

                    // G1: If superclass changed (5 classes), every vanilla constructor MUST be replaced (super() call owner changed)
                    if (superChangedClasses.contains(cls) && cr != null) {
                        for (MethodNode fmn : fcn.methods) {
                            if ("<init>".equals(fmn.name) && findMethod(vcn, fmn.name, fmn.desc) != null) {
                                String sig = fmn.name + fmn.desc;
                                MethodNode vmn = findMethod(vcn, fmn.name, fmn.desc);
                                MethodRecord mr = cr.methods.computeIfAbsent(sig, s -> {
                                    String iDesc = srgToInter.mapMethodDesc(fmn.desc);
                                    MethodRecord r = new MethodRecord(cls, cr.inter, fmn.name, fmn.name, fmn.desc, iDesc, "init", false);
                                    r.vanillaReturnCount = countReturnInsns(vmn);
                                    r.forgeReturnCount = countReturnInsns(fmn);
                                    return r;
                                });
                                mr.hunkIds.addAll(cr.superHunkIds);
                                data.modifiedVanillaMethodsByInter.putIfAbsent(mr.interKey(), mr);
                            }
                        }
                    }

                    // G2: If any field changed descriptor, every vanilla method accessing that field has changed bytecode
                    if (cr != null && !cr.changedFields.isEmpty()) {
                        for (FieldRecord fr : cr.changedFields.values()) {
                            String oldMojDesc = null;
                            for (FieldNode vfn : vcn.fields) {
                                if (vfn.name.equals(fr.srgName)) { oldMojDesc = vfn.desc; break; }
                            }
                            if (oldMojDesc == null) continue;
                            for (MethodNode vmn : vcn.methods) {
                                if (!methodAccessesField(vmn, cls, fr.srgName, oldMojDesc)) continue;
                                MethodNode fmn = findMethod(fcn, vmn.name, vmn.desc);
                                if (fmn != null) {
                                    String sig = fmn.name + fmn.desc;
                                    MethodRecord mr = cr.methods.computeIfAbsent(sig, s -> {
                                        String iName = srgToInter.mapMethodName(cls, fmn.name, fmn.desc);
                                        String iDesc = srgToInter.mapMethodDesc(fmn.desc);
                                        MethodRecord r = new MethodRecord(cls, cr.inter, fmn.name, iName, fmn.desc, iDesc, methodKind(fmn), false);
                                        r.vanillaReturnCount = countReturnInsns(vmn);
                                        r.forgeReturnCount = countReturnInsns(fmn);
                                        return r;
                                    });
                                    mr.hunkIds.addAll(fr.hunkIds);
                                    data.modifiedVanillaMethodsByInter.putIfAbsent(mr.interKey(), mr);
                                } else {
                                    // Vanilla method removed/renamed in Forge (e.g. LootDataType.m_278763_, PotionBrewing$Mix.<init>(3))
                                    // and references the old field descriptor that no longer exists!
                                    String iName = srgToInter.mapMethodName(cls, vmn.name, vmn.desc);
                                    String iDesc = srgToInter.mapMethodDesc(vmn.desc);
                                    cr.removedVanillaMethodsForChangedFields.add(iName + iDesc);
                                }
                            }
                        }
                    }

                    // G3: Add ALL Forge-added non-lambda methods in this class (e.g. helpers, bridge methods, overloads)
                    // so every Forge-added member is explicitly present in manifest.json (D7 supplement 2)
                    Map<String, MethodNode> vMethods = new HashMap<>();
                    for (MethodNode vmn : vcn.methods) vMethods.put(vmn.name + vmn.desc, vmn);
                    for (MethodNode fmn : fcn.methods) {
                        String sig = fmn.name + fmn.desc;
                        if (vMethods.containsKey(sig)) continue;
                        if (fmn.name.startsWith("lambda$") || fmn.name.startsWith("access$")) continue;
                        if (isAnonymousClassName(cls) && !Objects.equals(vcn.superName, fcn.superName)) continue;
                        ClassRecord cr2 = data.classes.computeIfAbsent(cls, c -> new ClassRecord(c, mappings.mapClass(c)));
                        cr2.methods.computeIfAbsent(sig, s -> {
                            String iName = srgToInter.mapMethodName(cls, fmn.name, fmn.desc);
                            String iDesc = srgToInter.mapMethodDesc(fmn.desc);
                            return new MethodRecord(cls, cr2.inter, fmn.name, iName, fmn.desc, iDesc, methodKind(fmn), true);
                        });
                    }

                    // G4: Ensure any synthetic Forge field ($SwitchMap$..., anonymous val$...) referenced by
                    // manifest methods is added to addedFields, and for anonymous classes using val$ fields,
                    // include all methods accessing val$ (including <init>) so captured locals stay initialized.
                    ClassRecord crFinal = data.classes.get(cls);
                    if (crFinal != null && !crFinal.methods.isEmpty()
                            && !(isAnonymousClassName(cls) && !Objects.equals(vcn.superName, fcn.superName))) {
                        Map<String, FieldNode> vFieldMap = new HashMap<>();
                        Set<String> vFieldNames = new HashSet<>();
                        for (FieldNode vfn : vcn.fields) {
                            vFieldMap.put(vfn.name + ":" + vfn.desc, vfn);
                            vFieldNames.add(vfn.name);
                        }
                        Map<String, FieldNode> fFieldMap = new HashMap<>();
                        for (FieldNode ffn : fcn.fields) fFieldMap.put(ffn.name + ":" + ffn.desc, ffn);

                        boolean usesValField = false;
                        Set<String> neededSynthFields = new LinkedHashSet<>();
                        for (MethodRecord mr : crFinal.methods.values()) {
                            MethodNode fmn = findMethod(fcn, mr.srgName, mr.mojDesc);
                            if (fmn == null || fmn.instructions == null) continue;
                            for (AbstractInsnNode insn = fmn.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                                if (insn instanceof FieldInsnNode fi && fi.owner.equals(cls)) {
                                    String fk = fi.name + ":" + fi.desc;
                                    if (!vFieldNames.contains(fi.name) && fFieldMap.containsKey(fk)) {
                                        neededSynthFields.add(fk);
                                        if (fi.name.startsWith("val$")) usesValField = true;
                                    }
                                }
                            }
                        }

                        if (usesValField && isAnonymousClassName(cls)) {
                            // Include all vanilla methods of this anonymous class whose Forge counterpart reads/writes val$*
                            for (MethodNode fmn : fcn.methods) {
                                if (fmn.instructions == null) continue;
                                boolean touchesVal = false;
                                for (AbstractInsnNode insn = fmn.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                                    if (insn instanceof FieldInsnNode fi && fi.owner.equals(cls)) {
                                        String fk = fi.name + ":" + fi.desc;
                                        if (!vFieldNames.contains(fi.name) && fFieldMap.containsKey(fk)) {
                                            neededSynthFields.add(fk);
                                            if (fi.name.startsWith("val$")) touchesVal = true;
                                        }
                                    }
                                }
                                if (touchesVal) {
                                    MethodNode vmn = findMethod(vcn, fmn.name, fmn.desc);
                                    if (vmn != null) {
                                        String sig = fmn.name + fmn.desc;
                                        MethodRecord mr = crFinal.methods.computeIfAbsent(sig, s -> {
                                            String iName = srgToInter.mapMethodName(cls, fmn.name, fmn.desc);
                                            String iDesc = srgToInter.mapMethodDesc(fmn.desc);
                                            MethodRecord r = new MethodRecord(cls, crFinal.inter, fmn.name, iName, fmn.desc, iDesc, methodKind(fmn), false);
                                            r.vanillaReturnCount = countReturnInsns(vmn);
                                            r.forgeReturnCount = countReturnInsns(fmn);
                                            return r;
                                        });
                                        data.modifiedVanillaMethodsByInter.putIfAbsent(mr.interKey(), mr);
                                    }
                                }
                            }
                        }

                        for (String fk : neededSynthFields) {
                            FieldNode ffn = fFieldMap.get(fk);
                            String fInterName = srgToInter.mapFieldName(cls, ffn.name, ffn.desc);
                            String fInterDesc = srgToInter.mapDesc(ffn.desc);
                            crFinal.addedFields.putIfAbsent(fk,
                                    new FieldRecord(cls, crFinal.inter, ffn.name, fInterName, null, ffn.desc, fInterDesc, ffn.access, true));
                        }
                    }

                    // G5: Safety net — any vanilla method whose Forge bytecode introduces a net/minecraftforge/
                    // reference not present in vanilla MUST be included as a modified vanilla method.
                    if (!(isAnonymousClassName(cls) && !Objects.equals(vcn.superName, fcn.superName))) {
                        for (MethodNode fmn : fcn.methods) {
                            if (fmn.name.startsWith("lambda$") || fmn.name.startsWith("access$")) continue;
                            MethodNode vmn = findMethod(vcn, fmn.name, fmn.desc);
                            if (vmn == null) continue;
                            if (!methodIntroducesForgeRefs(vmn, fmn)) continue;
                            String sig = fmn.name + fmn.desc;
                            ClassRecord cr5 = data.classes.computeIfAbsent(cls, c -> new ClassRecord(c, mappings.mapClass(c)));
                            MethodRecord mr = cr5.methods.computeIfAbsent(sig, s -> {
                                String iName = srgToInter.mapMethodName(cls, fmn.name, fmn.desc);
                                String iDesc = srgToInter.mapMethodDesc(fmn.desc);
                                MethodRecord r = new MethodRecord(cls, cr5.inter, fmn.name, iName, fmn.desc, iDesc, methodKind(fmn), false);
                                r.vanillaReturnCount = countReturnInsns(vmn);
                                r.forgeReturnCount = countReturnInsns(fmn);
                                return r;
                            });
                            data.modifiedVanillaMethodsByInter.putIfAbsent(mr.interKey(), mr);
                        }

                        // G6: Record all patch-level method and field access widenings (e.g. record canonical ctors,
                        // protected->public methods widened directly in .java.patch rather than accesstransformer.cfg).
                        for (MethodNode fmn : fcn.methods) {
                            MethodNode vmn = findMethod(vcn, fmn.name, fmn.desc);
                            if (vmn == null) continue;
                            if (isAccessWidened(vmn.access, fmn.access)) {
                                ClassRecord cr6 = data.classes.computeIfAbsent(cls, c -> new ClassRecord(c, mappings.mapClass(c)));
                                String iName = srgToInter.mapMethodName(cls, fmn.name, fmn.desc);
                                String iDesc = srgToInter.mapMethodDesc(fmn.desc);
                                cr6.widenedMethods.putIfAbsent(fmn.name + fmn.desc,
                                        new WidenedMemberRecord(fmn.name, iName, fmn.desc, iDesc, fmn.access));
                            }
                        }
                        Map<String, FieldNode> vfByNameDesc = new HashMap<>();
                        for (FieldNode vfn : vcn.fields) vfByNameDesc.put(vfn.name + ":" + vfn.desc, vfn);
                        for (FieldNode ffn : fcn.fields) {
                            FieldNode vfn = vfByNameDesc.get(ffn.name + ":" + ffn.desc);
                            if (vfn == null) continue;
                            if (isAccessWidened(vfn.access, ffn.access)) {
                                ClassRecord cr6 = data.classes.computeIfAbsent(cls, c -> new ClassRecord(c, mappings.mapClass(c)));
                                String iName = srgToInter.mapFieldName(cls, ffn.name, ffn.desc);
                                String iDesc = srgToInter.mapDesc(ffn.desc);
                                cr6.widenedFields.putIfAbsent(ffn.name + ":" + ffn.desc,
                                        new WidenedMemberRecord(ffn.name, iName, ffn.desc, iDesc, ffn.access));
                            }
                        }
                    }
                }

                // G4b: Cross-class synthetic helper closure within the patch family (e.g. inner class calling
                // outer class synthetic access$100 bridge method added by Forge, like WorldSelectionList#access$100).
                Set<String> familySet = new HashSet<>(family);
                boolean addedCrossSynth = true;
                while (addedCrossSynth) {
                    addedCrossSynth = false;
                    for (String cls : family) {
                        ClassRecord cr = data.classes.get(cls);
                        ClassNode fcn = forgeNodes.get(cls);
                        if (cr == null || fcn == null || cr.methods.isEmpty()) continue;
                        List<MethodRecord> snapshot = new ArrayList<>(cr.methods.values());
                        for (MethodRecord mr : snapshot) {
                            MethodNode fmn = findMethod(fcn, mr.srgName, mr.mojDesc);
                            if (fmn == null || fmn.instructions == null) continue;
                            for (AbstractInsnNode insn = fmn.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                                String refOwner = null, refName = null, refDesc = null;
                                if (insn instanceof MethodInsnNode mi && !mi.owner.equals(cls) && familySet.contains(mi.owner)) {
                                    refOwner = mi.owner; refName = mi.name; refDesc = mi.desc;
                                } else if (insn instanceof InvokeDynamicInsnNode indy && indy.bsmArgs != null) {
                                    for (Object arg : indy.bsmArgs) {
                                        if (arg instanceof Handle h && !h.getOwner().equals(cls) && familySet.contains(h.getOwner())) {
                                            refOwner = h.getOwner(); refName = h.getName(); refDesc = h.getDesc();
                                            break;
                                        }
                                    }
                                }
                                if (refOwner == null) continue;
                                ClassNode targetVcn = vanillaNodes.get(refOwner);
                                ClassNode targetFcn = forgeNodes.get(refOwner);
                                if (targetVcn == null || targetFcn == null) continue;
                                if (isAnonymousClassName(refOwner) && !Objects.equals(targetVcn.superName, targetFcn.superName)) continue;
                                if (findMethod(targetVcn, refName, refDesc) != null) continue;
                                MethodNode targetFmn = findMethod(targetFcn, refName, refDesc);
                                if (targetFmn == null) continue;
                                String targetSig = refName + refDesc;
                                ClassRecord targetCr = data.classes.computeIfAbsent(refOwner, c -> new ClassRecord(c, mappings.mapClass(c)));
                                if (!targetCr.methods.containsKey(targetSig)) {
                                    String iName = srgToInter.mapMethodName(refOwner, refName, refDesc);
                                    String iDesc = srgToInter.mapMethodDesc(refDesc);
                                    targetCr.methods.put(targetSig,
                                            new MethodRecord(refOwner, targetCr.inter, refName, iName, refDesc, iDesc, methodKind(targetFmn), true));
                                    addedCrossSynth = true;
                                }
                            }
                        }
                    }
                }
            }
        }
        return data;
    }

    static boolean isAccessWidened(int vanillaAccess, int forgeAccess) {
        if ((forgeAccess & Opcodes.ACC_PUBLIC) != 0 && (vanillaAccess & Opcodes.ACC_PUBLIC) == 0) return true;
        if ((forgeAccess & Opcodes.ACC_PROTECTED) != 0 && (vanillaAccess & (Opcodes.ACC_PUBLIC | Opcodes.ACC_PROTECTED)) == 0) return true;
        if ((forgeAccess & (Opcodes.ACC_PUBLIC | Opcodes.ACC_PROTECTED | Opcodes.ACC_PRIVATE)) == 0
                && (vanillaAccess & Opcodes.ACC_PRIVATE) != 0) return true;
        if ((forgeAccess & Opcodes.ACC_FINAL) == 0 && (vanillaAccess & Opcodes.ACC_FINAL) != 0) return true;
        return false;
    }

    static boolean methodIntroducesForgeRefs(MethodNode vmn, MethodNode fmn) {
        if (fmn.instructions == null) return false;
        Set<String> fRefs = collectForgeInsnRefs(fmn);
        if (fRefs.isEmpty()) return false;
        fRefs.removeAll(collectForgeInsnRefs(vmn));
        return !fRefs.isEmpty();
    }

    static Set<String> collectForgeInsnRefs(MethodNode mn) {
        Set<String> out = new HashSet<>();
        if (mn == null || mn.instructions == null) return out;
        for (AbstractInsnNode n = mn.instructions.getFirst(); n != null; n = n.getNext()) {
            if (n instanceof MethodInsnNode m && m.owner.startsWith("net/minecraftforge/")) {
                out.add("M:" + m.owner + "#" + m.name + m.desc);
            } else if (n instanceof FieldInsnNode f && f.owner.startsWith("net/minecraftforge/")) {
                out.add("F:" + f.owner + "." + f.name + ":" + f.desc);
            } else if (n instanceof TypeInsnNode t && t.desc.startsWith("net/minecraftforge/")) {
                out.add("T:" + t.desc);
            }
        }
        return out;
    }

    static boolean isParamRenameOnlyHunk(List<String> deleted, List<String> added) {
        if (deleted.isEmpty() || deleted.size() != added.size()) return false;
        Pattern pParam = Pattern.compile("\\bp_\\d+_\\b");
        for (int i = 0; i < deleted.size(); i++) {
            String d = pParam.matcher(deleted.get(i)).replaceAll("PARAM").trim();
            String a = pParam.matcher(added.get(i)).replaceAll("PARAM").trim();
            if (!d.equals(a)) return false;
        }
        return true;
    }

    static boolean methodAccessesField(MethodNode mn, String owner, String name, String desc) {
        if (mn.instructions == null) return false;
        for (AbstractInsnNode i = mn.instructions.getFirst(); i != null; i = i.getNext()) {
            if (i instanceof FieldInsnNode fi && fi.owner.equals(owner) && fi.name.equals(name) && fi.desc.equals(desc)) {
                return true;
            }
        }
        return false;
    }

    static String findReferencedMethod(MethodNode mn, Set<String> targetMojSigs) {
        if (mn == null || mn.instructions == null || targetMojSigs.isEmpty()) return null;
        for (AbstractInsnNode i = mn.instructions.getFirst(); i != null; i = i.getNext()) {
            if (i instanceof MethodInsnNode mi) {
                String key = mi.owner + "#" + mi.name + mi.desc;
                if (targetMojSigs.contains(key)) return key;
            } else if (i instanceof InvokeDynamicInsnNode indy && indy.bsmArgs != null) {
                for (Object arg : indy.bsmArgs) {
                    if (arg instanceof Handle h) {
                        String key = h.getOwner() + "#" + h.getName() + h.getDesc();
                        if (targetMojSigs.contains(key)) return key;
                    }
                }
            }
        }
        return null;
    }

    static boolean methodReferencesAnySameClassMethod(MethodNode mn, String owner, Set<String> targetSigs) {
        if (mn.instructions == null) return false;
        for (AbstractInsnNode i = mn.instructions.getFirst(); i != null; i = i.getNext()) {
            if (i instanceof MethodInsnNode mi && mi.owner.equals(owner) && targetSigs.contains(mi.name + mi.desc)) {
                return true;
            }
            if (i instanceof InvokeDynamicInsnNode indy && indy.bsmArgs != null) {
                for (Object arg : indy.bsmArgs) {
                    if (arg instanceof Handle h && h.getOwner().equals(owner) && targetSigs.contains(h.getName() + h.getDesc())) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    static boolean containsToken(String line, String token) {
        int idx = line.indexOf(token);
        while (idx >= 0) {
            boolean leftOk = idx == 0 || !Character.isJavaIdentifierPart(line.charAt(idx - 1));
            int end = idx + token.length();
            boolean rightOk = end == line.length() || !Character.isJavaIdentifierPart(line.charAt(end));
            if (leftOk && rightOk) return true;
            idx = line.indexOf(token, idx + 1);
        }
        return false;
    }

    static void classifyRemainingHunk(
            HunkRecord hr,
            String topClass,
            List<String> family,
            List<String> addedTexts,
            List<String> deletedTexts,
            List<String> contextTexts,
            ExtractionData data,
            MappingIndex mappings,
            Map<String, ClassNode> vanillaNodes,
            Map<String, ClassNode> forgeNodes,
            Remapper srgToInter
    ) {
        List<String> nonBlank = new ArrayList<>();
        for (String s : addedTexts) { String t = s.trim(); if (!t.isEmpty()) nonBlank.add(t); }
        for (String s : deletedTexts) { String t = s.trim(); if (!t.isEmpty()) nonBlank.add(t); }

        if (nonBlank.isEmpty()) {
            hr.owners.add(new HunkOwner("source_only", "whitespace:" + mappings.mapClass(topClass), "Whitespace-only hunk"));
            return;
        }
        boolean allImportsCommentsAnnotationsOrBraces = true;
        boolean hasImport = false, hasAnnotation = false;
        for (String t : nonBlank) {
            if (t.startsWith("import ") || t.startsWith("package ")) { hasImport = true; continue; }
            if (t.startsWith("@")) { hasAnnotation = true; continue; }
            if (t.startsWith("//") || t.startsWith("/*") || t.startsWith("*") || t.endsWith("*/") || t.equals("{") || t.equals("}")) continue;
            allImportsCommentsAnnotationsOrBraces = false;
            break;
        }
        if (allImportsCommentsAnnotationsOrBraces) {
            String tag = hasAnnotation ? "annotation_or_comment:" : (hasImport ? "import_or_comment:" : "comment_or_brace:");
            hr.owners.add(new HunkOwner("source_only", tag + mappings.mapClass(topClass), "Non-executable source-only hunk"));
            return;
        }

        // Check if it modifies a field declaration (access/final/generic/init) in any class of family
        for (String cls : family) {
            ClassNode fcn = forgeNodes.get(cls);
            ClassNode vcn = vanillaNodes.get(cls);
            if (fcn == null || vcn == null) continue;
            for (FieldNode ffn : fcn.fields) {
                for (String t : nonBlank) {
                    if (containsToken(t, ffn.name)) {
                        ClassRecord cr = data.classes.computeIfAbsent(cls, c -> new ClassRecord(c, mappings.mapClass(c)));
                        String iName = srgToInter.mapFieldName(cls, ffn.name, ffn.desc);
                        hr.owners.add(new HunkOwner("class_header_or_access", cr.inter + "." + iName, "Field modifier/signature/init hunk: " + ffn.name));
                        return;
                    }
                }
            }
            // Check if it modifies a method declaration (modifier/throws/generics/parameter rename) in any class of family
            for (MethodNode fmn : fcn.methods) {
                if (fmn.name.equals("<init>") || fmn.name.equals("<clinit>")) continue;
                for (String t : nonBlank) {
                    if (t.contains(fmn.name + "(")) {
                        MethodNode vmn = findMethod(vcn, fmn.name, fmn.desc);
                        ClassRecord cr = data.classes.computeIfAbsent(cls, c -> new ClassRecord(c, mappings.mapClass(c)));
                        String sig = fmn.name + fmn.desc;
                        boolean isAdded = (vmn == null);
                        MethodRecord mr = cr.methods.computeIfAbsent(sig, s -> {
                            String iName = srgToInter.mapMethodName(cls, fmn.name, fmn.desc);
                            String iDesc = srgToInter.mapMethodDesc(fmn.desc);
                            MethodRecord r = new MethodRecord(cls, cr.inter, fmn.name, iName, fmn.desc, iDesc, methodKind(fmn), isAdded);
                            if (!isAdded) {
                                r.vanillaReturnCount = countReturnInsns(vmn);
                                r.forgeReturnCount = countReturnInsns(fmn);
                            }
                            return r;
                        });
                        mr.hunkIds.add(hr.id);
                        if (!isAdded) data.modifiedVanillaMethodsByInter.putIfAbsent(mr.interKey(), mr);
                        hr.owners.add(new HunkOwner(isAdded ? "added_method" : "modified_method", mr.interKey(), "Declaration change: " + cls + "#" + sig));
                        return;
                    }
                }
            }
        }

        // Check if it matches a class declaration (e.g. public/protected/final/generic change)
        for (String t : nonBlank) {
            Matcher cm = CLASS_HEADER_LINE.matcher(t);
            if (cm.find()) {
                String simple = cm.group(2);
                for (String cls : family) {
                    String cs = cls.contains("$") ? cls.substring(cls.lastIndexOf('$') + 1) : cls.substring(cls.lastIndexOf('/') + 1);
                    if (cs.equals(simple)) {
                        ClassRecord cr = data.classes.computeIfAbsent(cls, c -> new ClassRecord(c, mappings.mapClass(c)));
                        hr.owners.add(new HunkOwner("class_header_or_access", cr.inter, "Class declaration hunk: " + t));
                        return;
                    }
                }
            }
        }

        // Check enum constant or Forge-added class reference in nonBlank
        for (String cls : family) {
            if (data.addedClasses.containsKey(cls)) {
                AddedClassRecord acr = data.addedClasses.get(cls);
                acr.hunkIds.add(hr.id);
                hr.owners.add(new HunkOwner("added_class", acr.inter, "Added class hunk: " + cls));
                return;
            }
        }

        // Check if purely constructor header change (search topClass simple name)
        String topSimple = topClass.substring(topClass.lastIndexOf('/') + 1);
        for (String t : nonBlank) {
            if (t.contains(topSimple + "(")) {
                ClassNode vcn = vanillaNodes.get(topClass);
                ClassNode fcn = forgeNodes.get(topClass);
                if (vcn != null && fcn != null) {
                    ClassRecord cr = data.classes.computeIfAbsent(topClass, c -> new ClassRecord(c, mappings.mapClass(c)));
                    for (MethodNode fmn : fcn.methods) {
                        if ("<init>".equals(fmn.name)) {
                            MethodNode vmn = findMethod(vcn, fmn.name, fmn.desc);
                            String sig = fmn.name + fmn.desc;
                            boolean isAdded = (vmn == null);
                            MethodRecord mr = cr.methods.computeIfAbsent(sig, s -> {
                                String iDesc = srgToInter.mapMethodDesc(fmn.desc);
                                MethodRecord r = new MethodRecord(topClass, cr.inter, fmn.name, fmn.name, fmn.desc, iDesc, "init", isAdded);
                                if (!isAdded) {
                                    r.vanillaReturnCount = countReturnInsns(vmn);
                                    r.forgeReturnCount = countReturnInsns(fmn);
                                }
                                return r;
                            });
                            mr.hunkIds.add(hr.id);
                            if (!isAdded) data.modifiedVanillaMethodsByInter.putIfAbsent(mr.interKey(), mr);
                            hr.owners.add(new HunkOwner(isAdded ? "added_method" : "modified_method", mr.interKey(), "Ctor header: " + topClass + "#" + sig));
                        }
                    }
                    if (!hr.owners.isEmpty()) return;
                }
            }
        }

        // Fallback: explicitly categorize as source_only with first changed snippet (never leave empty!)
        String snippet = nonBlank.get(0);
        if (snippet.length() > 80) snippet = snippet.substring(0, 80);
        hr.owners.add(new HunkOwner("source_only", "other:" + mappings.mapClass(topClass), snippet));
    }

    // ==================== STEP 2: STATIC MIXIN OVERLAP & RETURN/TAIL ANALYSIS ====================

    static final class Refmap {
        final Map<String, Map<String, String>> mappings = new HashMap<>();

        static Refmap parse(String jsonText) {
            Refmap r = new Refmap();
            try {
                JsonObject root = JsonParser.parseString(jsonText).getAsJsonObject();
                if (root.has("mappings") && root.get("mappings").isJsonObject()) loadSection(r, root.getAsJsonObject("mappings"));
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
                    if (me.getValue().isJsonPrimitive()) m.put(me.getKey(), me.getValue().getAsString());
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
        String value, target, shift = "NONE", sliceId = "";
        int ordinal = -1, opcode = -1;
        final List<String> args = new ArrayList<>();
    }

    static final class SliceSpec {
        String id = "";
        AtSpec from, to;
    }

    static final class ConstantSpec {
        boolean hasInt, hasFloat, hasLong, hasDouble, hasString, hasClass, hasNull;
        int intVal, ordinal = -1;
        float floatVal;
        long longVal;
        double doubleVal;
        String stringVal, classVal, sliceId = "";
        final List<String> expandZeroConditions = new ArrayList<>();
    }

    static final class TargetMember {
        String owner, name, desc;
        boolean isField;
    }

    static final class OverlapRow {
        String methodKey;
        String mojOwner, interOwner, srgName, interName, mojDesc, interDesc;
        String modSlug;
        String mixinClass;
        boolean isRenderMod;
        String annotationType;
        String injectionPoint;
        boolean targetsReturnOrTail;
        String verdict;
        String detail;
    }

    static Object getAnnValue(AnnotationNode an, String key) {
        if (an == null || an.values == null) return null;
        for (int i = 0; i < an.values.size(); i += 2) {
            if (key.equals(an.values.get(i))) return an.values.get(i + 1);
        }
        return null;
    }

    static AtSpec parseAt(AnnotationNode an, Refmap refmap, String mixinClass, boolean remap) {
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

    static SliceSpec parseSlice(AnnotationNode an, Refmap refmap, String mixinClass, boolean remap) {
        SliceSpec sp = new SliceSpec();
        String id = (String) getAnnValue(an, "id");
        if (id != null) sp.id = id;
        AnnotationNode from = (AnnotationNode) getAnnValue(an, "from");
        if (from != null) sp.from = parseAt(from, refmap, mixinClass, remap);
        AnnotationNode to = (AnnotationNode) getAnnValue(an, "to");
        if (to != null) sp.to = parseAt(to, refmap, mixinClass, remap);
        return sp;
    }

    static ConstantSpec parseConstant(AnnotationNode an) {
        ConstantSpec cs = new ConstantSpec();
        if (getAnnValue(an, "intValue") instanceof Integer i) { cs.hasInt = true; cs.intVal = i; }
        if (getAnnValue(an, "floatValue") instanceof Float f) { cs.hasFloat = true; cs.floatVal = f; }
        if (getAnnValue(an, "longValue") instanceof Long l) { cs.hasLong = true; cs.longVal = l; }
        if (getAnnValue(an, "doubleValue") instanceof Double d) { cs.hasDouble = true; cs.doubleVal = d; }
        if (getAnnValue(an, "stringValue") instanceof String s) { cs.hasString = true; cs.stringVal = s; }
        if (getAnnValue(an, "classValue") instanceof Type t) { cs.hasClass = true; cs.classVal = t.getInternalName(); }
        if (getAnnValue(an, "nullValue") instanceof Boolean b && b) cs.hasNull = true;
        Integer ord = (Integer) getAnnValue(an, "ordinal");
        if (ord != null) cs.ordinal = ord;
        if (getAnnValue(an, "expandZeroConditions") instanceof List<?> list) {
            for (Object o : list) if (o instanceof String[] arr && arr.length == 2) cs.expandZeroConditions.add(arr[1]);
        }
        String sid = (String) getAnnValue(an, "slice");
        if (sid != null) cs.sliceId = sid;
        return cs;
    }

    static TargetMember parseTargetSelector(String s) {
        if (s == null || s.isEmpty()) return null;
        s = s.trim().replaceAll("\\s*:\\s*", ":");
        TargetMember tm = new TargetMember();
        if (s.startsWith("L") && s.contains(";")) {
            int semi = s.indexOf(';');
            tm.owner = s.substring(1, semi).replace('.', '/');
            String rest = s.substring(semi + 1);
            if (rest.isEmpty()) return tm;
            int paren = rest.indexOf('(');
            int colon = rest.indexOf(':');
            if (paren >= 0 && (colon < 0 || paren < colon)) { tm.name = rest.substring(0, paren); tm.desc = rest.substring(paren); }
            else if (colon >= 0) { tm.name = rest.substring(0, colon); tm.desc = rest.substring(colon + 1); tm.isField = true; }
            else tm.name = rest;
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

    static List<Integer> findAtMatches(MethodNode mn, AtSpec at, int startIdx, int endIdx) {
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
                if (mn.instructions.get(i) instanceof MethodInsnNode min) {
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
                if (mn.instructions.get(i) instanceof FieldInsnNode fin) {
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
            String targetClass = null, ctorDesc = null;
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
                if (mn.instructions.get(i) instanceof TypeInsnNode tin && tin.getOpcode() == Opcodes.NEW) {
                    if (!targetClass.equals(tin.desc)) continue;
                    if (ctorDesc != null) {
                        boolean matchedCtor = false;
                        for (int j = i + 1; j <= Math.min(hi, i + 40); j++) {
                            if (mn.instructions.get(j) instanceof MethodInsnNode min && min.getOpcode() == Opcodes.INVOKESPECIAL
                                    && min.owner.equals(targetClass) && min.name.equals("<init>") && min.desc.equals(ctorDesc)) {
                                matchedCtor = true; break;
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
                String k = a.substring(0, eq).trim(), v = a.substring(eq + 1).trim();
                switch (k) {
                    case "intValue" -> { cs.hasInt = true; cs.intVal = Integer.parseInt(v); }
                    case "floatValue" -> { cs.hasFloat = true; cs.floatVal = Float.parseFloat(v); }
                    case "longValue" -> { cs.hasLong = true; cs.longVal = Long.parseLong(v); }
                    case "doubleValue" -> { cs.hasDouble = true; cs.doubleVal = Double.parseDouble(v); }
                    case "stringValue" -> { cs.hasString = true; cs.stringVal = v; }
                    case "nullValue" -> cs.hasNull = Boolean.parseBoolean(v);
                    case "classValue" -> {
                        cs.hasClass = true;
                        String c = v.replace('.', '/');
                        if (c.startsWith("L") && c.endsWith(";")) c = c.substring(1, c.length() - 1);
                        cs.classVal = c;
                    }
                    case "expandZeroConditions" -> cs.expandZeroConditions.add(v);
                }
            }
            return findConstantMatches(mn, cs, lo, hi);
        }
        if ("JUMP".equals(kind)) {
            for (int i = lo; i <= hi; i++) {
                if (mn.instructions.get(i) instanceof JumpInsnNode && (at.opcode < 0 || mn.instructions.get(i).getOpcode() == at.opcode)) matches.add(i);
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
        if ("MIXINEXTRAS:EXPRESSION".equals(kind) || kind.contains("EXPRESSION") || "CUSTOM".equals(kind)) return null;
        if ("INSTANCEOF".equals(kind) || "CHECKCAST".equals(kind)) {
            int expectedOp = "INSTANCEOF".equals(kind) ? Opcodes.INSTANCEOF : Opcodes.CHECKCAST;
            String t = at.target;
            if (t != null) {
                t = t.trim().replace('.', '/');
                if (t.startsWith("L") && t.endsWith(";")) t = t.substring(1, t.length() - 1);
            }
            for (int i = lo; i <= hi; i++) {
                if (mn.instructions.get(i) instanceof TypeInsnNode tin && tin.getOpcode() == expectedOp) {
                    if (t == null || t.isEmpty() || t.equals(tin.desc)) matches.add(i);
                }
            }
            return matches;
        }
        if (at.opcode >= 0) {
            for (int i = lo; i <= hi; i++) if (mn.instructions.get(i).getOpcode() == at.opcode) matches.add(i);
            return matches;
        }
        return null;
    }

    static List<Integer> findConstantMatches(MethodNode mn, ConstantSpec cs, int lo, int hi) {
        List<Integer> matches = new ArrayList<>();
        if (!(cs.hasInt || cs.hasFloat || cs.hasLong || cs.hasDouble || cs.hasString || cs.hasClass || cs.hasNull)) return null;
        for (int i = lo; i <= hi; i++) {
            AbstractInsnNode insn = mn.instructions.get(i);
            int op = insn.getOpcode();
            if (cs.hasNull && op == Opcodes.ACONST_NULL) { matches.add(i); continue; }
            if (cs.hasInt) {
                Integer val = (op >= Opcodes.ICONST_M1 && op <= Opcodes.ICONST_5) ? (op - Opcodes.ICONST_0)
                        : (insn instanceof IntInsnNode iin && (op == Opcodes.BIPUSH || op == Opcodes.SIPUSH) ? iin.operand
                        : (insn instanceof LdcInsnNode ldc && ldc.cst instanceof Integer iv ? iv : null));
                if (val != null && val == cs.intVal) { matches.add(i); continue; }
                if (cs.intVal == 0 && !cs.expandZeroConditions.isEmpty() && insn instanceof JumpInsnNode
                        && op >= Opcodes.IFEQ && op <= Opcodes.IFLE) { matches.add(i); continue; }
            }
            if (cs.hasFloat) {
                Float val = op == Opcodes.FCONST_0 ? 0f : op == Opcodes.FCONST_1 ? 1f : op == Opcodes.FCONST_2 ? 2f
                        : (insn instanceof LdcInsnNode ldc && ldc.cst instanceof Float fv ? fv : null);
                if (val != null && Float.compare(val, cs.floatVal) == 0) { matches.add(i); continue; }
            }
            if (cs.hasLong) {
                Long val = op == Opcodes.LCONST_0 ? 0L : op == Opcodes.LCONST_1 ? 1L
                        : (insn instanceof LdcInsnNode ldc && ldc.cst instanceof Long lv ? lv : null);
                if (val != null && val == cs.longVal) { matches.add(i); continue; }
            }
            if (cs.hasDouble) {
                Double val = op == Opcodes.DCONST_0 ? 0.0 : op == Opcodes.DCONST_1 ? 1.0
                        : (insn instanceof LdcInsnNode ldc && ldc.cst instanceof Double dv ? dv : null);
                if (val != null && Double.compare(val, cs.doubleVal) == 0) { matches.add(i); continue; }
            }
            if (cs.hasString && insn instanceof LdcInsnNode ldc && cs.stringVal.equals(ldc.cst)) { matches.add(i); continue; }
            if (cs.hasClass && insn instanceof LdcInsnNode ldc && ldc.cst instanceof Type t && cs.classVal.equals(t.getInternalName())) matches.add(i);
        }
        return matches;
    }

    static int[] resolveSliceRange(MethodNode mn, SliceSpec slice) {
        int start = 0, end = mn.instructions.size() - 1;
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
        ExactTypeInterpreter(Map<String, List<String>> parentsMap) { super(Opcodes.ASM9); this.parentsMap = parentsMap; }

        @Override public BasicValue newValue(Type type) {
            if (type == null) return BasicValue.UNINITIALIZED_VALUE;
            if (type.getSort() == Type.VOID) return null;
            if (type.getSort() == Type.OBJECT || type.getSort() == Type.ARRAY) return new BasicValue(type);
            return super.newValue(type);
        }
        @Override public BasicValue newOperation(AbstractInsnNode insn) throws AnalyzerException {
            if (insn.getOpcode() == Opcodes.NEW) return newValue(Type.getObjectType(((TypeInsnNode) insn).desc));
            if (insn.getOpcode() == Opcodes.ACONST_NULL) return new BasicValue(Type.getObjectType("null"));
            if (insn.getOpcode() == Opcodes.LDC) {
                Object cst = ((LdcInsnNode) insn).cst;
                if (cst instanceof String) return newValue(Type.getObjectType("java/lang/String"));
                if (cst instanceof Type) return newValue(Type.getObjectType("java/lang/Class"));
            }
            return super.newOperation(insn);
        }
        @Override public BasicValue unaryOperation(AbstractInsnNode insn, BasicValue value) throws AnalyzerException {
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
        @Override public BasicValue binaryOperation(AbstractInsnNode insn, BasicValue v1, BasicValue v2) throws AnalyzerException {
            if (insn.getOpcode() == Opcodes.AALOAD && v1 != null && v1.getType() != null && v1.getType().getSort() == Type.ARRAY) {
                String d = v1.getType().getDescriptor();
                if (d.length() > 1) return newValue(Type.getType(d.substring(1)));
            }
            return super.binaryOperation(insn, v1, v2);
        }
        @Override public BasicValue merge(BasicValue v1, BasicValue v2) {
            if (v1.equals(v2)) return v1;
            Type t1 = v1.getType(), t2 = v2.getType();
            if (t1 != null && t2 != null) {
                if ("null".equals(t1.getInternalName()) && (t2.getSort() == Type.OBJECT || t2.getSort() == Type.ARRAY)) return v2;
                if ("null".equals(t2.getInternalName()) && (t1.getSort() == Type.OBJECT || t1.getSort() == Type.ARRAY)) return v1;
                if (t1.getSort() == Type.OBJECT && t2.getSort() == Type.OBJECT) {
                    return new BasicValue(Type.getObjectType(findCommonSuper(t1.getInternalName(), t2.getInternalName())));
                }
                if ((t1.getSort() == Type.OBJECT || t1.getSort() == Type.ARRAY) && (t2.getSort() == Type.OBJECT || t2.getSort() == Type.ARRAY)) {
                    return BasicValue.REFERENCE_VALUE;
                }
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

    static Map<String, List<String>> INTER_PARENTS_GLOBAL = Collections.emptyMap();

    static Frame<BasicValue>[] analyzeFrames(String owner, MethodNode mn) {
        try { return new Analyzer<>(new ExactTypeInterpreter(INTER_PARENTS_GLOBAL)).analyze(owner, mn); }
        catch (Exception e) { return null; }
    }

    static List<String> getLocalTypesAt(Frame<BasicValue>[] frames, int insnIdx, int firstLocalSlot) {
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

    static int firstNonParamSlot(MethodNode mn) {
        int slot = ((mn.access & Opcodes.ACC_STATIC) != 0) ? 0 : 1;
        for (Type arg : Type.getArgumentTypes(mn.desc)) slot += arg.getSize();
        return slot;
    }

    static List<String> nonTopPrefix(List<String> locs, int limit) {
        List<String> out = new ArrayList<>();
        for (String s : locs) {
            if ("TOP".equals(s)) continue;
            out.add(s);
            if (out.size() >= limit) break;
        }
        return out;
    }

    static String slotType(Frame<BasicValue> f, int slot) {
        if (slot < 0 || slot >= f.getLocals()) return "OOB";
        BasicValue v = f.getLocal(slot);
        if (v == null || v == BasicValue.UNINITIALIZED_VALUE) return "TOP";
        return v.getType() != null ? v.getType().getDescriptor() : "REF";
    }

    static int countMatchingSlots(Frame<BasicValue> f, String targetDesc) {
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

    static final Map<String, String> MIXIN_ANNS = Map.ofEntries(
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

    static String[] evaluateInjection(
            String interOwner, MethodNode vanillaMn, MethodNode forgeMn,
            String annType, AnnotationNode ann, MethodNode handlerMn,
            Refmap refmap, String mixinClass, boolean defaultRemap, boolean[] outReturnOrTail
    ) {
        if ("@Overwrite".equals(annType)) return new String[]{V_OVERWRITE, "Method overwritten by mixin"};
        if ("@WrapMethod".equals(annType)) return new String[]{V_UNAFFECTED, "Wraps entire method signature"};

        Boolean annRemap = (Boolean) getAnnValue(ann, "remap");
        boolean remap = annRemap != null ? annRemap : defaultRemap;

        Map<String, SliceSpec> slices = new HashMap<>();
        Object sliceObj = getAnnValue(ann, "slice");
        if (sliceObj instanceof AnnotationNode san) { SliceSpec sp = parseSlice(san, refmap, mixinClass, remap); slices.put(sp.id, sp); }
        else if (sliceObj instanceof List<?> list) {
            for (Object o : list) if (o instanceof AnnotationNode san) { SliceSpec sp = parseSlice(san, refmap, mixinClass, remap); slices.put(sp.id, sp); }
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
                    if (pa.desc.endsWith("/Local;")) { localParamAnns.add(pa); localParamTypes.add(handlerArgs[p]); }
                }
            }
        }

        boolean capturesLocals = false;
        String localsMode = "NO_CAPTURE";
        if ("@Inject".equals(annType)) {
            if (getAnnValue(ann, "locals") instanceof String[] arr && arr.length == 2) {
                localsMode = arr[1];
                if (!"NO_CAPTURE".equals(localsMode)) capturesLocals = true;
            }
        }

        if ("@ModifyConstant".equals(annType)) {
            List<ConstantSpec> cspecs = new ArrayList<>();
            Object cObj = getAnnValue(ann, "constant");
            if (cObj instanceof AnnotationNode can) cspecs.add(parseConstant(can));
            else if (cObj instanceof List<?> list) for (Object o : list) if (o instanceof AnnotationNode can) cspecs.add(parseConstant(can));
            if (cspecs.isEmpty()) return new String[]{V_UNKNOWN, "No @Constant specified"};
            for (ConstantSpec cs : cspecs) {
                SliceSpec sp = slices.get(cs.sliceId);
                int[] vr = resolveSliceRange(vanillaMn, sp), fr = resolveSliceRange(forgeMn, sp);
                if (vr == null || fr == null) return new String[]{V_UNKNOWN, "Unparseable slice"};
                if (fr[0] < 0) return new String[]{V_BROKEN, "Slice boundary disappeared in Forge"};
                if (vr[0] < 0) return new String[]{V_UNKNOWN, "Slice not found in vanilla"};
                List<Integer> vm = findConstantMatches(vanillaMn, cs, vr[0], vr[1]);
                List<Integer> fm = findConstantMatches(forgeMn, cs, fr[0], fr[1]);
                if (vm == null || fm == null) return new String[]{V_UNKNOWN, "Constant spec unparseable"};
                if (vm.isEmpty()) return new String[]{V_UNKNOWN, "Constant not found in vanilla"};
                if (fm.isEmpty()) return new String[]{V_BROKEN, "Constant disappeared in Forge"};
                if (cs.ordinal >= 0 && cs.ordinal >= fm.size()) return new String[]{V_BROKEN, "Constant ordinal out of range"};
                if (cs.ordinal < 0 && vm.size() != fm.size()) return new String[]{V_BROKEN, "Constant count changed: " + vm.size() + "->" + fm.size()};
            }
            return new String[]{V_UNAFFECTED, "Constant target preserved"};
        }

        List<AtSpec> ats = new ArrayList<>();
        Object atObj = getAnnValue(ann, "at");
        if (atObj instanceof AnnotationNode aan) ats.add(parseAt(aan, refmap, mixinClass, remap));
        else if (atObj instanceof List<?> list) for (Object o : list) if (o instanceof AnnotationNode aan) ats.add(parseAt(aan, refmap, mixinClass, remap));

        if ("@ModifyReturnValue".equals(annType) && ats.isEmpty()) {
            AtSpec retAt = new AtSpec(); retAt.value = "RETURN"; ats.add(retAt);
        }
        if ("@WrapOperation".equals(annType) && ats.isEmpty() && getAnnValue(ann, "constant") != null) {
            return evaluateInjection(interOwner, vanillaMn, forgeMn, "@ModifyConstant", ann, handlerMn, refmap, mixinClass, defaultRemap, outReturnOrTail);
        }
        if (ats.isEmpty()) return new String[]{V_UNKNOWN, "No @At specified"};

        for (AtSpec at : ats) {
            if ("RETURN".equals(at.value) || "TAIL".equals(at.value)) outReturnOrTail[0] = true;
        }

        Frame<BasicValue>[] vFrames = null, fFrames = null;
        boolean needFrames = capturesLocals || "@ModifyVariable".equals(annType) || !localParamAnns.isEmpty();
        List<String> notes = new ArrayList<>();

        for (AtSpec at : ats) {
            SliceSpec sp = slices.get(at.sliceId);
            int[] vr = resolveSliceRange(vanillaMn, sp), fr = resolveSliceRange(forgeMn, sp);
            if (vr == null || fr == null) return new String[]{V_UNKNOWN, "Unparseable slice"};
            if (vr[0] < 0) return new String[]{V_UNKNOWN, "Slice not matched in vanilla"};
            if (fr[0] < 0) return new String[]{V_BROKEN, "Slice boundary disappeared in Forge"};

            List<Integer> vm = findAtMatches(vanillaMn, at, vr[0], vr[1]);
            List<Integer> fm = findAtMatches(forgeMn, at, fr[0], fr[1]);
            if (vm == null || fm == null) return new String[]{V_UNKNOWN, "Unsupported/unparseable @At(" + at.value + ")"};
            if (vm.isEmpty()) return new String[]{V_UNKNOWN, "Target not matched in vanilla: " + at.value + " " + at.target};
            if (fm.isEmpty()) return new String[]{V_BROKEN, "Target disappeared in Forge: " + at.value + " " + at.target};

            List<Integer> vPicked = new ArrayList<>(), fPicked = new ArrayList<>();
            if (at.ordinal >= 0) {
                if (at.ordinal >= vm.size()) return new String[]{V_UNKNOWN, "Ordinal " + at.ordinal + " >= vanilla matches " + vm.size()};
                if (at.ordinal >= fm.size()) return new String[]{V_BROKEN, "Ordinal " + at.ordinal + " >= Forge matches " + fm.size()};
                if ("RETURN".equals(at.value) && vm.size() != fm.size()) {
                    return new String[]{V_BROKEN, "RETURN count changed (" + vm.size() + "->" + fm.size() + ") with ordinal=" + at.ordinal};
                }
                vPicked.add(vm.get(at.ordinal));
                fPicked.add(fm.get(at.ordinal));
            } else {
                if (!"HEAD".equals(at.value) && !"TAIL".equals(at.value) && !"RETURN".equals(at.value)) {
                    if (vm.size() != fm.size()) {
                        return new String[]{V_BROKEN, "Match count changed: " + vm.size() + "->" + fm.size() + " for " + at.value + " " + at.target};
                    }
                    vPicked.addAll(vm); fPicked.addAll(fm);
                } else {
                    vPicked.add(vm.get(0)); fPicked.add(fm.get(0));
                }
            }

            if (needFrames) {
                if (vFrames == null) vFrames = analyzeFrames(interOwner, vanillaMn);
                if (fFrames == null) fFrames = analyzeFrames(interOwner, forgeMn);
                if (vFrames == null || fFrames == null) return new String[]{V_UNKNOWN, "ASM frame analysis failed"};
                int firstLocal = firstNonParamSlot(vanillaMn);

                for (int k = 0; k < Math.min(vPicked.size(), fPicked.size()); k++) {
                    int vi = vPicked.get(k), fi = fPicked.get(k);
                    List<String> vLocs = getLocalTypesAt(vFrames, vi, firstLocal);
                    List<String> fLocs = getLocalTypesAt(fFrames, fi, firstLocal);
                    if (vLocs == null || fLocs == null) return new String[]{V_UNKNOWN, "Unreachable frame at injection point"};

                    if (capturesLocals) {
                        int ciIdx = -1;
                        for (int p = 0; p < handlerArgs.length; p++) {
                            if (handlerArgs[p].getDescriptor().contains("CallbackInfo")) { ciIdx = p; break; }
                        }
                        int effectiveCaptured = Math.max(0, (ciIdx >= 0 ? (handlerArgs.length - ciIdx - 1) : 0) - localParamAnns.size());
                        if (effectiveCaptured > 0) {
                            List<String> vp = nonTopPrefix(vLocs, effectiveCaptured), fp = nonTopPrefix(fLocs, effectiveCaptured);
                            if (!vp.equals(fp)) return new String[]{V_BROKEN, "LocalCapture LVT changed (" + localsMode + "): " + vp + " -> " + fp};
                        } else if (!vLocs.equals(fLocs)) {
                            return new String[]{V_BROKEN, "LocalCapture LVT changed (" + localsMode + ")"};
                        }
                    }

                    if ("@ModifyVariable".equals(annType)) {
                        if (Boolean.TRUE.equals(getAnnValue(ann, "argsOnly"))) continue;
                        Object nameObj = getAnnValue(ann, "name");
                        if (nameObj != null) return new String[]{V_UNKNOWN, "@ModifyVariable uses LVT name=" + nameObj};
                        String targetDesc = Type.getReturnType(handlerMn.desc).getDescriptor();
                        Integer varIndex = (Integer) getAnnValue(ann, "index");
                        Integer varOrdinal = (Integer) getAnnValue(ann, "ordinal");
                        if (varIndex != null && varIndex >= 0) {
                            String vt = slotType(vFrames[vi], varIndex), ft = slotType(fFrames[fi], varIndex);
                            if (!Objects.equals(vt, ft)) return new String[]{V_BROKEN, "@ModifyVariable index=" + varIndex + " changed: " + vt + "->" + ft};
                        } else {
                            int vCnt = countMatchingSlots(vFrames[vi], targetDesc), fCnt = countMatchingSlots(fFrames[fi], targetDesc);
                            if (vCnt != fCnt) return new String[]{V_BROKEN, "@ModifyVariable local count for " + targetDesc + " changed: " + vCnt + "->" + fCnt};
                            if (varOrdinal != null && varOrdinal >= 0 && varOrdinal >= fCnt) return new String[]{V_BROKEN, "@ModifyVariable ordinal=" + varOrdinal + " OOB"};
                        }
                    }

                    for (int li = 0; li < localParamAnns.size(); li++) {
                        AnnotationNode lann = localParamAnns.get(li);
                        if (Boolean.TRUE.equals(getAnnValue(lann, "argsOnly"))) continue;
                        String ldesc = localParamTypes.get(li).getDescriptor();
                        if (ldesc.contains("mixinextras/sugar/ref/")) {
                            if (!vLocs.equals(fLocs)) return new String[]{V_BROKEN, "MixinExtras @Local ref LVT changed"};
                        } else {
                            Integer lIndex = (Integer) getAnnValue(lann, "index");
                            if (lIndex != null && lIndex >= 0) {
                                if (!Objects.equals(slotType(vFrames[vi], lIndex), slotType(fFrames[fi], lIndex))) {
                                    return new String[]{V_BROKEN, "@Local index=" + lIndex + " slot changed"};
                                }
                            } else {
                                int vCnt = countMatchingSlots(vFrames[vi], ldesc), fCnt = countMatchingSlots(fFrames[fi], ldesc);
                                if (vCnt != fCnt) return new String[]{V_BROKEN, "@Local count for " + ldesc + " changed: " + vCnt + "->" + fCnt};
                            }
                        }
                    }
                }
            }
            notes.add(at.value + (at.target != null ? " " + at.target : ""));
        }
        return new String[]{V_UNAFFECTED, "OK: " + String.join("; ", notes)};
    }

    static String formatInjectionPoint(AnnotationNode ann, String annType, Refmap refmap, String mixinClass, boolean defaultRemap) {
        if ("@Overwrite".equals(annType) || "@WrapMethod".equals(annType)) return annType.substring(1);
        Boolean ar = (Boolean) getAnnValue(ann, "remap");
        boolean remap = ar != null ? ar : defaultRemap;
        List<String> parts = new ArrayList<>();
        Object atObj = getAnnValue(ann, "at");
        if (atObj instanceof AnnotationNode aan) parts.add(formatAt(parseAt(aan, refmap, mixinClass, remap)));
        else if (atObj instanceof List<?> list) for (Object o : list) if (o instanceof AnnotationNode aan) parts.add(formatAt(parseAt(aan, refmap, mixinClass, remap)));
        if (getAnnValue(ann, "constant") != null) parts.add("CONSTANT");
        if (getAnnValue(ann, "locals") instanceof String[] arr && arr.length == 2 && !"NO_CAPTURE".equals(arr[1])) parts.add("locals=" + arr[1]);
        return String.join(" | ", parts);
    }

    static String formatAt(AtSpec at) {
        StringBuilder sb = new StringBuilder(at.value != null ? at.value : "?");
        if (at.target != null && !at.target.isEmpty()) sb.append(" ").append(at.target);
        if (at.ordinal >= 0) sb.append(" [ordinal=").append(at.ordinal).append("]");
        return sb.toString();
    }

    static AnnotationNode findAnnotation(List<AnnotationNode> vis, List<AnnotationNode> invis, String desc) {
        if (vis != null) for (AnnotationNode a : vis) if (desc.equals(a.desc)) return a;
        if (invis != null) for (AnnotationNode a : invis) if (desc.equals(a.desc)) return a;
        return null;
    }

    static List<MethodNode> resolveTargetMethods(ClassNode targetCn, String selector, String fallbackDesc) {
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

    static void scanModJarBytes(
            byte[] jarBytes, String topModSlug, boolean isRenderMod, boolean isFabricApiRoot,
            Set<String> fabricApiSubModIds,
            Map<String, MethodRecord> modMethodsByInter,
            Map<String, ClassNode> vanillaInterClasses,
            Map<String, ClassNode> forgeInterClasses,
            Map<String, ClassNode> coreModVanillaInterClasses,
            List<OverlapRow> rows, Set<String> seenMixinKeys
    ) throws IOException {
        Map<String, byte[]> entries = new HashMap<>();
        try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(jarBytes))) {
            ZipEntry ze;
            while ((ze = zis.getNextEntry()) != null) if (!ze.isDirectory()) entries.put(ze.getName(), zis.readAllBytes());
        } catch (Exception e) { return; }

        String modId = null;
        JsonObject fmj = null;
        if (entries.containsKey("fabric.mod.json")) {
            try {
                fmj = JsonParser.parseString(new String(entries.get("fabric.mod.json"), StandardCharsets.UTF_8)).getAsJsonObject();
                if (fmj.has("id")) modId = fmj.get("id").getAsString();
            } catch (Exception ignored) {}
        }
        if (isFabricApiRoot && modId != null) fabricApiSubModIds.add(modId);
        if (!isFabricApiRoot && modId != null && fabricApiSubModIds.contains(modId)) return;

        if (fmj != null && fmj.has("mixins") && fmj.get("mixins").isJsonArray()) {
            for (JsonElement el : fmj.getAsJsonArray("mixins")) {
                String cfgName = el.isJsonPrimitive() ? el.getAsString()
                        : (el.isJsonObject() && el.getAsJsonObject().has("config") ? el.getAsJsonObject().get("config").getAsString() : null);
                if (cfgName == null || !entries.containsKey(cfgName)) continue;
                parseMixinConfig(entries, cfgName, topModSlug, isRenderMod, modMethodsByInter, vanillaInterClasses, forgeInterClasses, coreModVanillaInterClasses, rows, seenMixinKeys);
            }
        }
        for (Map.Entry<String, byte[]> e : entries.entrySet()) {
            if (e.getKey().startsWith("META-INF/jars/") && e.getKey().endsWith(".jar")) {
                scanModJarBytes(e.getValue(), topModSlug, isRenderMod, isFabricApiRoot, fabricApiSubModIds,
                        modMethodsByInter, vanillaInterClasses, forgeInterClasses, coreModVanillaInterClasses, rows, seenMixinKeys);
            }
        }
    }

    static void parseMixinConfig(
            Map<String, byte[]> entries, String cfgName, String topModSlug, boolean isRenderMod,
            Map<String, MethodRecord> modMethodsByInter,
            Map<String, ClassNode> vanillaInterClasses, Map<String, ClassNode> forgeInterClasses,
            Map<String, ClassNode> coreModVanillaInterClasses,
            List<OverlapRow> rows, Set<String> seenMixinKeys
    ) {
        JsonObject cfg;
        try { cfg = JsonParser.parseString(new String(entries.get(cfgName), StandardCharsets.UTF_8)).getAsJsonObject(); }
        catch (Exception e) { return; }
        String pkg = cfg.has("package") ? cfg.get("package").getAsString().replace('.', '/') : "";
        Refmap refmap = new Refmap();
        if (cfg.has("refmap") && cfg.get("refmap").isJsonPrimitive()) {
            String rm = cfg.get("refmap").getAsString();
            if (entries.containsKey(rm)) refmap = Refmap.parse(new String(entries.get(rm), StandardCharsets.UTF_8));
        }
        for (String sec : new String[]{"mixins", "client", "server"}) {
            if (!cfg.has(sec) || !cfg.get(sec).isJsonArray()) continue;
            for (JsonElement el : cfg.getAsJsonArray(sec)) {
                if (!el.isJsonPrimitive()) continue;
                String clsInternal = (pkg.isEmpty() ? "" : pkg + "/") + el.getAsString().replace('.', '/');
                byte[] clsBytes = entries.get(clsInternal + ".class");
                if (clsBytes == null) continue;
                analyzeMixinClass(clsBytes, clsInternal, refmap, topModSlug, isRenderMod, modMethodsByInter, vanillaInterClasses, forgeInterClasses, coreModVanillaInterClasses, rows, seenMixinKeys);
            }
        }
    }

    static void analyzeMixinClass(
            byte[] clsBytes, String mixinClass, Refmap refmap, String topModSlug, boolean isRenderMod,
            Map<String, MethodRecord> modMethodsByInter,
            Map<String, ClassNode> vanillaInterClasses, Map<String, ClassNode> forgeInterClasses,
            Map<String, ClassNode> coreModVanillaInterClasses,
            List<OverlapRow> rows, Set<String> seenMixinKeys
    ) {
        ClassNode cn = readClassNode(clsBytes);
        AnnotationNode mixinAnn = findAnnotation(cn.visibleAnnotations, cn.invisibleAnnotations, "Lorg/spongepowered/asm/mixin/Mixin;");
        if (mixinAnn == null) return;
        Boolean clsRemapObj = (Boolean) getAnnValue(mixinAnn, "remap");
        boolean defaultRemap = clsRemapObj == null || clsRemapObj;

        List<String> targetClasses = new ArrayList<>();
        if (getAnnValue(mixinAnn, "value") instanceof List<?> list) {
            for (Object o : list) if (o instanceof Type t) targetClasses.add(t.getInternalName());
        }
        if (getAnnValue(mixinAnn, "targets") instanceof List<?> list) {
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
                Boolean mRemapObj = (Boolean) getAnnValue(an, "remap");
                boolean mRemap = mRemapObj != null ? mRemapObj : defaultRemap;

                List<String> rawMethods = new ArrayList<>();
                if ("@Overwrite".equals(annType)) {
                    String mapped = mRemap ? refmap.remap(mixinClass, mn.name + mn.desc) : (mn.name + mn.desc);
                    if (mapped.equals(mn.name + mn.desc) && mRemap) {
                        String only = refmap.remap(mixinClass, mn.name);
                        if (!only.equals(mn.name)) mapped = only;
                    }
                    rawMethods.add(mapped);
                } else {
                    Object mObj = getAnnValue(an, "method");
                    if (mObj instanceof List<?> list) for (Object o : list) rawMethods.add(mRemap ? refmap.remap(mixinClass, String.valueOf(o)) : String.valueOf(o));
                    else if (mObj instanceof String s) rawMethods.add(mRemap ? refmap.remap(mixinClass, s) : s);
                }

                for (String targetClass : targetClasses) {
                    ClassNode vcn = vanillaInterClasses.get(targetClass);
                    ClassNode fcn = forgeInterClasses.get(targetClass);
                    ClassNode cmVcn = coreModVanillaInterClasses.get(targetClass);
                    if (vcn == null || (fcn == null && cmVcn == null)) continue;
                    for (String sel : rawMethods) {
                        boolean isWildcard = "*".equals(sel) || (sel != null && sel.endsWith("*"));
                        Integer reqVal = (Integer) getAnnValue(an, "require");
                        boolean isOptional = (reqVal != null && reqVal == 0) || isWildcard || rawMethods.size() > 1;
                        for (MethodNode vmn : resolveTargetMethods(vcn, sel, "@Overwrite".equals(annType) ? mn.desc : null)) {
                            String mKey = targetClass + "#" + vmn.name + vmn.desc;
                            MethodRecord mr = modMethodsByInter.get(mKey);
                            if (mr == null) continue;
                            ClassNode effectiveTargetCn = ("coremod".equals(mr.source) && cmVcn != null) ? cmVcn : (fcn != null ? fcn : cmVcn);
                            MethodNode fmn = findMethod(effectiveTargetCn, vmn.name, vmn.desc);
                            String dedupKey = topModSlug + "|" + mixinClass + "#" + mn.name + mn.desc + "|" + annType + "|" + mKey;
                            if (!seenMixinKeys.add(dedupKey)) continue;

                            boolean[] retOrTail = new boolean[1];
                            String[] verdict = (fmn == null)
                                    ? new String[]{V_BROKEN, "Method signature removed/changed in Forge"}
                                    : evaluateInjection(targetClass, vmn, fmn, annType, an, mn, refmap, mixinClass, mRemap, retOrTail);
                            if (isOptional && V_UNKNOWN.equals(verdict[0]) && verdict[1] != null
                                    && (verdict[1].startsWith("Target not matched in vanilla") || verdict[1].startsWith("Slice not matched in vanilla"))) {
                                continue;
                            }

                            OverlapRow row = new OverlapRow();
                            row.methodKey = mKey;
                            row.mojOwner = mr.mojOwner;
                            row.interOwner = mr.interOwner;
                            row.srgName = mr.srgName;
                            row.interName = mr.interName;
                            row.mojDesc = mr.mojDesc;
                            row.interDesc = mr.interDesc;
                            row.modSlug = topModSlug;
                            row.mixinClass = mixinClass;
                            row.isRenderMod = isRenderMod;
                            row.annotationType = annType;
                            row.injectionPoint = formatInjectionPoint(an, annType, refmap, mixinClass, mRemap);
                            row.targetsReturnOrTail = retOrTail[0];
                            row.verdict = verdict[0];
                            row.detail = verdict[1];
                            rows.add(row);
                        }
                    }
                }
            }
        }
    }

    // ==================== STEP 1B: D17 LAUNCH-TIME TRANSFORMS (COREMODS + FML PLUGINS) ====================

    static boolean methodInsnsEqual(MethodNode a, MethodNode b) {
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

    static List<AbstractInsnNode> realInsns(InsnList list) {
        List<AbstractInsnNode> out = new ArrayList<>();
        if (list == null) return out;
        for (AbstractInsnNode n = list.getFirst(); n != null; n = n.getNext()) {
            if (n.getOpcode() >= 0) out.add(n);
        }
        return out;
    }

    static ClassNode remapClassNodeWithRemapper(ClassNode srgNode, Remapper remapper) {
        ClassNode out = new ClassNode();
        srgNode.accept(new ClassRemapper(out, remapper));
        return out;
    }

    @SuppressWarnings("unchecked")
    static void extractLaunchTransforms(
            ExtractionData data,
            MappingIndex mappings,
            Remapper srgToInter,
            Map<String, byte[]> vanillaBytes,
            Map<String, byte[]> forgeBytes
    ) throws Exception {
        // 1. Forge JS CoreMods directly from forge-universal.jar::META-INF/coremods.json
        try (ZipFile uzf = new ZipFile(FORGE_UNIVERSAL_JAR.toFile())) {
            ZipEntry cmIdx = uzf.getEntry("META-INF/coremods.json");
            if (cmIdx == null) throw new IllegalStateException("Missing META-INF/coremods.json in " + FORGE_UNIVERSAL_JAR);
            JsonObject idxObj = JsonParser.parseString(new String(uzf.getInputStream(cmIdx).readAllBytes(), StandardCharsets.UTF_8)).getAsJsonObject();

            Constructor<CoreMod> ctor = CoreMod.class.getDeclaredConstructor(ICoreModFile.class, ScriptEngine.class);
            ctor.setAccessible(true);
            Method initMethod = CoreMod.class.getDeclaredMethod("initialize");
            initMethod.setAccessible(true);
            Field jsField = CoreMod.class.getDeclaredField("javaScript");
            jsField.setAccessible(true);

            NashornScriptEngineFactory factory = new NashornScriptEngineFactory();
            ClassLoader cl = ManifestGenerator.class.getClassLoader();

            record CmTx(String cmId, String targetType, Set<String> mojClasses, String mName, String mDesc, String fName, CoreMod cm, JSObject fn) {}
            Map<String, List<CmTx>> txByMoj = new LinkedHashMap<>();

            for (Map.Entry<String, JsonElement> entry : idxObj.entrySet()) {
                String cmId = entry.getKey();
                String scriptPath = entry.getValue().getAsString();
                ScriptEngine engine = factory.getScriptEngine(new String[]{"--language=es6"}, cl);
                ICoreModFile cmFile = new ICoreModFile() {
                    @Override public Reader readCoreMod() throws IOException { return readZipEntry(uzf, scriptPath); }
                    @Override public Path getPath() { return Path.of(scriptPath); }
                    @Override public Reader getAdditionalFile(String fn) throws IOException { return readZipEntry(uzf, fn); }
                    @Override public String getOwnerId() { return "forge"; }
                };
                CoreMod coreMod = ctor.newInstance(cmFile, engine);
                initMethod.invoke(coreMod);
                if (coreMod.hasError()) throw new IllegalStateException("CoreMod init failed: " + cmId, coreMod.getError());

                CoreModManifestRecord cmRec = new CoreModManifestRecord(cmId, scriptPath);
                Map<String, CoreModTargetRecord> cmTargets = new LinkedHashMap<>();
                Map<String, ? extends Bindings> jsMap = (Map<String, ? extends Bindings>) jsField.get(coreMod);
                if (jsMap != null) {
                    for (Map.Entry<String, ? extends Bindings> te : jsMap.entrySet()) {
                        Bindings tb = te.getValue();
                        Map<?, ?> tMap = (Map<?, ?>) tb.get("target");
                        JSObject fn = (JSObject) tb.get("transformer");
                        String tType = String.valueOf(tMap.get("type"));
                        Set<String> classes = new LinkedHashSet<>();
                        String mn = null, md = null, fl = null;
                        if ("CLASS".equals(tType)) {
                            if (tMap.containsKey("names")) {
                                Object res = ((JSObject) tMap.get("names")).call(null, tMap);
                                if (res instanceof Map<?, ?> rm) for (Object v : rm.values()) classes.add(String.valueOf(v).replace('.', '/'));
                                else if (res instanceof Collection<?> col) for (Object v : col) classes.add(String.valueOf(v).replace('.', '/'));
                            } else if (tMap.containsKey("name")) {
                                classes.add(String.valueOf(tMap.get("name")).replace('.', '/'));
                            }
                        } else if ("METHOD".equals(tType)) {
                            classes.add(String.valueOf(tMap.get("class")).replace('.', '/'));
                            mn = ASMAPI.mapMethod(String.valueOf(tMap.get("methodName")));
                            md = String.valueOf(tMap.get("methodDesc"));
                        } else if ("FIELD".equals(tType)) {
                            classes.add(String.valueOf(tMap.get("class")).replace('.', '/'));
                            fl = ASMAPI.mapField(String.valueOf(tMap.get("fieldName")));
                        }
                        CmTx tx = new CmTx(cmId, tType, classes, mn, md, fl, coreMod, fn);
                        for (String c : classes) {
                            txByMoj.computeIfAbsent(c, k -> new ArrayList<>()).add(tx);
                            boolean present = forgeBytes.containsKey(c) || vanillaBytes.containsKey(c);
                            cmTargets.computeIfAbsent(c, k -> new CoreModTargetRecord(k, mappings.mapClass(k), present));
                        }
                    }
                }
                cmRec.targets.addAll(cmTargets.values());
                data.coremods.add(cmRec);
            }

            // Execute coremods on both Forge SRG nodes and Vanilla SRG nodes (with temporary Forge getter stubs)
            Map<String, CoreModTargetRecord> targetRecByKey = new HashMap<>();
            for (CoreModManifestRecord cmRec : data.coremods) {
                for (CoreModTargetRecord tr : cmRec.targets) targetRecByKey.put(cmRec.id + "|" + tr.moj, tr);
            }

            for (Map.Entry<String, List<CmTx>> e : txByMoj.entrySet()) {
                String moj = e.getKey();
                byte[] fb = forgeBytes.get(moj);
                byte[] vb = vanillaBytes.get(moj);
                if (fb == null && vb == null) continue;

                // Transform Forge SRG node (or vanilla if class has no .java.patch)
                byte[] baseForForge = fb != null ? fb : vb;
                ClassNode fBefore = readClassNode(baseForForge);
                ClassNode fAfter = readClassNode(baseForForge);
                Map<String, Set<String>> changedByCmOnForge = new LinkedHashMap<>();
                for (CmTx tx : e.getValue()) {
                    ClassNode snapBefore = cloneClassNode(fAfter);
                    CoreModTracker.setCoreMod(tx.cm());
                    try {
                        if ("CLASS".equals(tx.targetType())) tx.fn().call(null, fAfter);
                        else if ("METHOD".equals(tx.targetType())) {
                            for (MethodNode m : fAfter.methods) if (m.name.equals(tx.mName()) && m.desc.equals(tx.mDesc())) tx.fn().call(null, m);
                        } else if ("FIELD".equals(tx.targetType())) {
                            for (FieldNode f : fAfter.fields) if (f.name.equals(tx.fName())) tx.fn().call(null, f);
                        }
                    } finally {
                        CoreModTracker.clearCoreMod();
                    }
                    Map<String, MethodNode> bMap = new HashMap<>();
                    for (MethodNode m : snapBefore.methods) bMap.put(m.name + m.desc, m);
                    for (MethodNode m : fAfter.methods) {
                        String sig = m.name + m.desc;
                        MethodNode bm = bMap.get(sig);
                        if (bm == null || !methodInsnsEqual(bm, m)) {
                            changedByCmOnForge.computeIfAbsent(sig, k -> new LinkedHashSet<>()).add(tx.cmId());
                            CoreModTargetRecord tr = targetRecByKey.get(tx.cmId() + "|" + moj);
                            if (tr != null) tr.methods.add(sig);
                        }
                    }
                }
                data.postCoreModForgeSrgNodes.put(moj, fAfter);

                // Transform Vanilla SRG node (zero FernFlower noise) for pure-coremod methods
                ClassNode vAfter = null;
                if (vb != null) {
                    ClassNode vWork = readClassNode(vb);
                    Set<String> stubSigs = new HashSet<>();
                    if (fb != null) {
                        Map<String, FieldNode> ffMap = new HashMap<>();
                        for (FieldNode fn : fBefore.fields) ffMap.put(fn.name, fn);
                        for (FieldNode vfn : vWork.fields) if (ffMap.containsKey(vfn.name)) vfn.access = ffMap.get(vfn.name).access;
                        Set<String> vSigs = new HashSet<>();
                        for (MethodNode mn : vWork.methods) vSigs.add(mn.name + mn.desc);
                        for (MethodNode fmn : fBefore.methods) {
                            String sig = fmn.name + fmn.desc;
                            if (!vSigs.contains(sig)) {
                                vWork.methods.add(new MethodNode(Opcodes.ASM9, fmn.access, fmn.name, fmn.desc, fmn.signature, null));
                                stubSigs.add(sig);
                            }
                        }
                    }
                    for (CmTx tx : e.getValue()) {
                        CoreModTracker.setCoreMod(tx.cm());
                        try {
                            if ("CLASS".equals(tx.targetType())) tx.fn().call(null, vWork);
                            else if ("METHOD".equals(tx.targetType())) {
                                for (MethodNode m : vWork.methods) if (m.name.equals(tx.mName()) && m.desc.equals(tx.mDesc())) tx.fn().call(null, m);
                            } else if ("FIELD".equals(tx.targetType())) {
                                for (FieldNode f : vWork.fields) if (f.name.equals(tx.fName())) tx.fn().call(null, f);
                            }
                        } finally {
                            CoreModTracker.clearCoreMod();
                        }
                    }
                    if (!stubSigs.isEmpty()) vWork.methods.removeIf(mn -> stubSigs.contains(mn.name + mn.desc));
                    vAfter = vWork;
                    data.postCoreModVanillaSrgNodes.put(moj, vAfter);
                }

                // Merge every coremod-modified method into ClassRecord + modifiedVanillaMethodsByInter
                ClassNode vOrig = vb != null ? readClassNode(vb) : null;
                for (Map.Entry<String, Set<String>> me : changedByCmOnForge.entrySet()) {
                    String sig = me.getKey();
                    int p = sig.indexOf('(');
                    String srgName = sig.substring(0, p);
                    String mojDesc = sig.substring(p);
                    MethodNode fmn = findMethod(fAfter, srgName, mojDesc);
                    if (fmn == null) continue;
                    MethodNode vmn = vOrig != null ? findMethod(vOrig, srgName, mojDesc) : null;

                    ClassRecord cr = data.classes.get(moj);
                    MethodRecord existing = cr != null ? cr.methods.get(sig) : null;
                    if (existing != null) {
                        existing.coremodIds.addAll(me.getValue());
                        existing.source = "patch+coremod";
                    } else if (vmn != null && !srgName.startsWith("lambda$") && !srgName.startsWith("access$")) {
                        cr = data.classes.computeIfAbsent(moj, c -> new ClassRecord(c, mappings.mapClass(c)));
                        String iName = srgToInter.mapMethodName(moj, srgName, mojDesc);
                        String iDesc = srgToInter.mapMethodDesc(mojDesc);
                        MethodRecord mr = new MethodRecord(moj, cr.inter, srgName, iName, mojDesc, iDesc, methodKind(fmn), false);
                        mr.source = "coremod";
                        mr.coremodIds.addAll(me.getValue());
                        mr.vanillaReturnCount = countReturnInsns(vmn);
                        MethodNode cmVmn = vAfter != null ? findMethod(vAfter, srgName, mojDesc) : fmn;
                        mr.forgeReturnCount = countReturnInsns(cmVmn != null ? cmVmn : fmn);
                        cr.methods.put(sig, mr);
                        data.modifiedVanillaMethodsByInter.putIfAbsent(mr.interKey(), mr);
                    }
                }
            }
        }

        // 2. RuntimeEnumExtender across all effective Forge classes
        RuntimeEnumExtender enumExtender = new RuntimeEnumExtender();
        Set<String> allVanillaAndForge = new TreeSet<>(vanillaBytes.keySet());
        allVanillaAndForge.addAll(forgeBytes.keySet());
        for (String moj : allVanillaAndForge) {
            Type t = Type.getObjectType(moj);
            if (enumExtender.handlesClass(t, false).isEmpty()) continue;
            byte[] bytes = forgeBytes.getOrDefault(moj, vanillaBytes.get(moj));
            ClassNode cn = readClassNode(bytes);
            if ((cn.access & Opcodes.ACC_ENUM) == 0) continue;
            int flags = enumExtender.processClassWithFlags(ILaunchPluginService.Phase.AFTER, cn, t, "classloading");
            if (flags != 0) {
                List<String> creates = new ArrayList<>();
                for (MethodNode mn : cn.methods) {
                    if ("create".equals(mn.name) && (mn.access & Opcodes.ACC_STATIC) != 0) {
                        creates.add(mn.name + srgToInter.mapMethodDesc(mn.desc));
                    }
                }
                Collections.sort(creates);
                data.runtimeEnumExtenders.add(new EnumExtenderManifestRecord(moj, mappings.mapClass(moj), creates));
            }
        }

        // 3. ObjectHolderDefinalize across all vanilla classes and forge-universal.jar
        ObjectHolderDefinalize ohd = new ObjectHolderDefinalize();
        for (String moj : new TreeSet<>(vanillaBytes.keySet())) {
            Type t = Type.getObjectType(moj);
            if (ohd.handlesClass(t, false).isEmpty()) continue;
            byte[] bytes = forgeBytes.getOrDefault(moj, vanillaBytes.get(moj));
            ClassNode cn = readClassNode(bytes);
            int beforeFinal = countPublicStaticFinalObjFields(cn);
            int flags = ohd.processClassWithFlags(ILaunchPluginService.Phase.AFTER, cn, t, "classloading");
            if (flags != 0) {
                int afterFinal = countPublicStaticFinalObjFields(cn);
                data.objectHolderDefinalizes.add(new ObjectHolderManifestRecord(moj, mappings.mapClass(moj), "vanilla", beforeFinal - afterFinal));
            }
        }

        // 4. CapabilityTokenSubclass, ObjectHolderDefinalize (Forge), EventAccessTransformer, EventSubclassTransformer on forge-universal.jar
        CapabilityTokenSubclass capToken = new CapabilityTokenSubclass();
        EventAccessTransformer eventAt = new EventAccessTransformer();
        Map<String, byte[]> univBytes = loadClassBytes(FORGE_UNIVERSAL_JAR);
        Map<String, String> superMap = new HashMap<>();
        for (Map.Entry<String, byte[]> e : univBytes.entrySet()) {
            ClassReader cr = new ClassReader(e.getValue());
            if (cr.getSuperName() != null) superMap.put(cr.getClassName(), cr.getSuperName());
        }
        data.eventSubclassTransformerClasses.add("net/minecraftforge/eventbus/api/Event");
        for (String cls : new TreeSet<>(univBytes.keySet())) {
            byte[] raw = univBytes.get(cls);
            Type t = Type.getObjectType(cls);
            if (!ohd.handlesClass(t, false).isEmpty()) {
                ClassNode cn = readClassNode(raw);
                int bf = countPublicStaticFinalObjFields(cn);
                if (ohd.processClassWithFlags(ILaunchPluginService.Phase.AFTER, cn, t, "classloading") != 0) {
                    int af = countPublicStaticFinalObjFields(cn);
                    data.objectHolderDefinalizes.add(new ObjectHolderManifestRecord(cls, mappings.mapClass(cls), "forge", Math.max(1, bf - af)));
                }
            }
            if (!capToken.handlesClass(t, false).isEmpty()) {
                ClassNode cn = readClassNode(raw);
                if (capToken.processClassWithFlags(ILaunchPluginService.Phase.AFTER, cn, t, "classloading") != 0) {
                    data.capabilityTokenSubclasses.add(new CapabilityTokenManifestRecord(cls, mappings.mapClass(cls)));
                }
            }
            {
                ClassNode cn = readClassNode(raw);
                if (eventAt.transform(cn, t)) {
                    data.eventAccessTransformerClasses.add(cls);
                }
            }
            {
                ClassReader cr = new ClassReader(raw);
                if ((cr.getAccess() & Opcodes.ACC_INTERFACE) == 0 && isSubclassOfEvent(cr.getSuperName(), superMap)) {
                    data.eventSubclassTransformerClasses.add(cls);
                }
            }
        }
    }

    static boolean isSubclassOfEvent(String superName, Map<String, String> superMap) {
        String cur = superName;
        Set<String> seen = new HashSet<>();
        while (cur != null && seen.add(cur)) {
            if ("net/minecraftforge/eventbus/api/Event".equals(cur)) return true;
            cur = superMap.get(cur);
        }
        return false;
    }

    static int countPublicStaticFinalObjFields(ClassNode cn) {
        int c = 0;
        int psf = Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC | Opcodes.ACC_FINAL;
        for (FieldNode fn : cn.fields) {
            if ((fn.access & psf) == psf && fn.desc.startsWith("L")) c++;
        }
        return c;
    }

    static ClassNode cloneClassNode(ClassNode src) {
        ClassNode copy = new ClassNode();
        src.accept(copy);
        return copy;
    }

    static Reader readZipEntry(ZipFile zf, String path) throws IOException {
        String norm = path.startsWith("/") ? path.substring(1) : path;
        ZipEntry ze = zf.getEntry(norm);
        if (ze == null) throw new FileNotFoundException("Missing entry in jar: " + norm);
        return new StringReader(new String(zf.getInputStream(ze).readAllBytes(), StandardCharsets.UTF_8));
    }

    // ==================== MAIN ====================

    public static void main(String[] args) throws Exception {
        long t0 = System.currentTimeMillis();
        MappingIndex mappings = new MappingIndex();
        mappings.load();
        mappings.loadHierarchyFromJar(VANILLA_SRG_CLIENT_JAR);
        mappings.loadHierarchyFromJar(VANILLA_SRG_SERVER_JAR);
        INTER_PARENTS_GLOBAL = mappings.interParents;
        Remapper srgToInter = mappings.createSrgToInterRemapper();

        Map<String, byte[]> vanillaBytes = loadClassBytes(VANILLA_SRG_CLIENT_JAR, VANILLA_SRG_SERVER_JAR);
        Map<String, byte[]> forgeBytes = loadClassBytes(FORGE_PATCHED_JAR);

        ExtractionData data = extractAll(mappings, srgToInter, vanillaBytes, forgeBytes);
        extractLaunchTransforms(data, mappings, srgToInter, vanillaBytes, forgeBytes);

        // Remap all classes with modified vanilla methods (including D17 coremod targets) for Mixin static analysis
        Map<String, ClassNode> vanillaInterClasses = new HashMap<>();
        Map<String, ClassNode> forgeInterClasses = new HashMap<>();
        Map<String, ClassNode> coreModVanillaInterClasses = new HashMap<>();
        Set<String> mojNeeded = new HashSet<>();
        for (MethodRecord mr : data.modifiedVanillaMethodsByInter.values()) mojNeeded.add(mr.mojOwner);
        for (String mojCls : mojNeeded) {
            byte[] vb = vanillaBytes.get(mojCls);
            if (vb == null) continue;
            String ic = mappings.mapClass(mojCls);
            vanillaInterClasses.put(ic, remapClassNode(vb, srgToInter));
            ClassNode postCmForge = data.postCoreModForgeSrgNodes.get(mojCls);
            if (postCmForge != null) {
                forgeInterClasses.put(ic, remapClassNodeWithRemapper(postCmForge, srgToInter));
            } else {
                byte[] fb = forgeBytes.get(mojCls);
                if (fb != null) forgeInterClasses.put(ic, remapClassNode(fb, srgToInter));
            }
            ClassNode postCmVanilla = data.postCoreModVanillaSrgNodes.get(mojCls);
            if (postCmVanilla != null) {
                coreModVanillaInterClasses.put(ic, remapClassNodeWithRemapper(postCmVanilla, srgToInter));
            }
        }

        // Scan Fabric API + Top 100 mods
        JsonObject modManifest = JsonParser.parseString(Files.readString(MODRINTH_MANIFEST, StandardCharsets.UTF_8)).getAsJsonObject();
        List<OverlapRow> overlapRows = new ArrayList<>();
        Set<String> seenMixinKeys = new HashSet<>();
        Set<String> fabricApiSubModIds = new HashSet<>();

        Path fapiPath = resolveCachedModPath(
                modManifest.getAsJsonObject("fabric_api").get("local_path").getAsString(),
                CACHE.resolve("downloads")
        );
        scanModJarBytes(Files.readAllBytes(fapiPath), "fabric-api", false, true, fabricApiSubModIds,
                data.modifiedVanillaMethodsByInter, vanillaInterClasses, forgeInterClasses, coreModVanillaInterClasses, overlapRows, seenMixinKeys);

        for (JsonElement el : modManifest.getAsJsonArray("top_mods")) {
            JsonObject m = el.getAsJsonObject();
            Path p = resolveCachedModPath(m.get("local_path").getAsString(), CACHE.resolve("mods"));
            if (!Files.exists(p)) continue;
            scanModJarBytes(Files.readAllBytes(p), m.get("slug").getAsString(), m.get("is_render_mod").getAsBoolean(), false,
                    fabricApiSubModIds, data.modifiedVanillaMethodsByInter, vanillaInterClasses, forgeInterClasses, coreModVanillaInterClasses, overlapRows, seenMixinKeys);
        }

        // Build conflicts map
        Map<String, ConflictEntry> conflicts = new LinkedHashMap<>();

        // 1) Static analysis conflicts (broken + overwrite + unknown) & render conflicts
        for (OverlapRow r : overlapRows) {
            if (V_UNAFFECTED.equals(r.verdict)) continue;
            ConflictEntry ce = conflicts.computeIfAbsent(r.methodKey,
                    k -> new ConflictEntry(r.mojOwner, r.interOwner, r.srgName, r.interName, r.mojDesc, r.interDesc));
            String src = V_UNKNOWN.equals(r.verdict) ? "static_unknown" : "static_analysis";
            ce.sources.add(new ConflictSource(r.modSlug, r.isRenderMod, src, r.annotationType, r.injectionPoint, r.verdict + ": " + r.detail));
        }

        // 2) D16 Fabric Loader rewritten entrypoints & branding methods
        for (FabricLoaderPatch flp : D16_LOADER_PATCHES) {
            String interOwner = mappings.mapClass(flp.mojOwner());
            String interName = srgToInter.mapMethodName(flp.mojOwner(), flp.srgName(), flp.mojDesc());
            String interDesc = srgToInter.mapMethodDesc(flp.mojDesc());
            String mKey = interOwner + "#" + interName + interDesc;
            ConflictEntry ce = conflicts.computeIfAbsent(mKey,
                    k -> new ConflictEntry(flp.mojOwner(), interOwner, flp.srgName(), interName, flp.mojDesc(), interDesc));
            ce.sources.add(new ConflictSource(flp.patchName(), false, "d16_loader", "GameTransformer", "loader_patch", flp.reason()));
        }

        // 3) Optional runtime_conflicts.json discovered by real Mixin Audit (Step 4)
        // Index ALL manifest methods (both modified vanilla and Forge-added) by interKey
        Map<String, MethodRecord> allMethodsByInter = new LinkedHashMap<>(data.modifiedVanillaMethodsByInter);
        for (ClassRecord cr : data.classes.values()) {
            for (MethodRecord mr : cr.methods.values()) {
                allMethodsByInter.putIfAbsent(mr.interKey(), mr);
            }
        }
        Map<String, JsonObject> runtimeFieldConflicts = new LinkedHashMap<>();
        if (Files.exists(RUNTIME_CONFLICTS_IN)) {
            JsonArray arr = JsonParser.parseString(Files.readString(RUNTIME_CONFLICTS_IN, StandardCharsets.UTF_8)).getAsJsonArray();
            for (JsonElement el : arr) {
                JsonObject obj = el.getAsJsonObject();
                String kind = obj.has("kind") ? obj.get("kind").getAsString() : "method";
                if ("changed_field".equals(kind)) {
                    runtimeFieldConflicts.put(obj.get("field_inter").getAsString(), obj);
                    continue;
                }
                String mKey = obj.get("method_inter").getAsString();
                MethodRecord mr = allMethodsByInter.get(mKey);
                if (mr == null) {
                    System.err.println("[WARN] runtime_conflicts.json method not found in manifest: " + mKey);
                    continue;
                }
                ConflictEntry ce = conflicts.computeIfAbsent(mKey,
                        k -> new ConflictEntry(mr.mojOwner, mr.interOwner, mr.srgName, mr.interName, mr.mojDesc, mr.interDesc));
                ce.sources.add(new ConflictSource(
                        obj.get("mod").getAsString(),
                        obj.has("render_mod") && obj.get("render_mod").getAsBoolean(),
                        "runtime_audit",
                        obj.has("annotation") ? obj.get("annotation").getAsString() : "mixin",
                        obj.has("mixin_class") ? obj.get("mixin_class").getAsString() : "",
                        obj.get("reason").getAsString()
                ));
            }
        }

        // Finalize active / renderOnly flags before coupling checks
        for (ConflictEntry ce : conflicts.values()) {
            boolean anyNonRender = ce.sources.stream().anyMatch(s -> !s.renderMod);
            boolean anyRender = ce.sources.stream().anyMatch(s -> s.renderMod);
            ce.renderOnly = !anyNonRender && anyRender;
            ce.hasRenderConflict = anyRender;
            ce.active = anyNonRender;
        }

        // Cache ClassNodes for coupling passes (4a-4e)
        Map<String, ClassNode> vanillaNodeCache = new HashMap<>();
        Map<String, ClassNode> forgeNodeCache = new HashMap<>();
        for (ClassRecord cr : data.classes.values()) {
            byte[] vb = vanillaBytes.get(cr.moj);
            if (vb != null) vanillaNodeCache.put(cr.moj, readClassNode(vb));
            byte[] fb = forgeBytes.get(cr.moj);
            if (fb != null) forgeNodeCache.put(cr.moj, readClassNode(fb));
        }

        // Collect all modified vanilla methods whose ACC_STATIC changed between vanilla and Forge
        Map<String, MethodRecord> staticChangedMethods = new LinkedHashMap<>();
        Map<String, Boolean> staticChangedIsPrivate = new HashMap<>();
        for (ClassRecord cr : data.classes.values()) {
            ClassNode vcn = vanillaNodeCache.get(cr.moj);
            ClassNode fcn = forgeNodeCache.get(cr.moj);
            if (vcn == null || fcn == null) continue;
            for (MethodRecord mr : cr.methods.values()) {
                if (mr.isAdded) continue;
                MethodNode vmn = findMethod(vcn, mr.srgName, mr.mojDesc);
                MethodNode fmn = findMethod(fcn, mr.srgName, mr.mojDesc);
                if (vmn != null && fmn != null
                        && ((vmn.access & Opcodes.ACC_STATIC) != (fmn.access & Opcodes.ACC_STATIC))) {
                    String mojKey = cr.moj + "#" + mr.srgName + mr.mojDesc;
                    staticChangedMethods.put(mojKey, mr);
                    staticChangedIsPrivate.put(mojKey, (vmn.access & Opcodes.ACC_PRIVATE) != 0);
                }
            }
        }

        // Fixed-point coupling across 4a (changed fields), 4b (cross-class conflicting added methods),
        // 4c (anonymous val$ fields), and 4d (ACC_STATIC modifier changes)
        boolean anyCoupled = true;
        while (anyCoupled) {
            anyCoupled = false;

            // 4a) Field-type-change coupling check (same-class and cross-class)
            for (ClassRecord cr : data.classes.values()) {
                if (cr.changedFields.isEmpty()) continue;
                ClassNode vcn = vanillaNodeCache.get(cr.moj);
                if (vcn == null) continue;
                boolean classHasConflictingChangedField = cr.changedFields.values().stream().anyMatch(f -> "conflict".equals(f.action));
                for (FieldRecord fr : cr.changedFields.values()) {
                    if ("conflict".equals(fr.action)) continue;
                    String oldMojDesc = null;
                    for (FieldNode vfn : vcn.fields) if (vfn.name.equals(fr.srgName)) { oldMojDesc = vfn.desc; break; }
                    if (oldMojDesc == null) continue;

                    String fieldInterKey = cr.inter + "." + fr.interName;
                    JsonObject rtFieldConf = runtimeFieldConflicts.get(fieldInterKey);
                    String couplingReason = null;
                    String couplingMod = "artynis:field_coupling";
                    String couplingSource = "field_coupling";

                    if (rtFieldConf != null) {
                        couplingReason = rtFieldConf.get("reason").getAsString();
                        couplingMod = rtFieldConf.get("mod").getAsString();
                        couplingSource = "runtime_audit_field_coupling";
                    } else if (classHasConflictingChangedField && !cr.removedVanillaMethodsForChangedFields.isEmpty()) {
                        couplingReason = "Co-occurs in " + cr.moj + " with another conflicting changed_field sharing superseded vanilla ctor/method";
                    } else {
                        for (ClassRecord otherCr : data.classes.values()) {
                            ClassNode ovcn = vanillaNodeCache.get(otherCr.moj);
                            if (ovcn == null) continue;
                            for (MethodRecord mr : otherCr.methods.values()) {
                                if (mr.isAdded) continue;
                                ConflictEntry ce = conflicts.get(mr.interKey());
                                if (ce != null && ce.active) {
                                    MethodNode vmn = findMethod(ovcn, mr.srgName, mr.mojDesc);
                                    if (vmn != null && methodAccessesField(vmn, cr.moj, fr.srgName, oldMojDesc)) {
                                        couplingReason = "Shares field " + cr.moj + "." + fr.srgName + " (type changed in Forge) with conflicting method " + mr.mojOwner + "#" + mr.srgName + mr.mojDesc;
                                        break;
                                    }
                                }
                            }
                            if (couplingReason != null) break;
                        }
                    }

                    if (couplingReason != null) {
                        fr.action = "conflict";
                        anyCoupled = true;
                        for (ClassRecord otherCr : data.classes.values()) {
                            ClassNode ovcn = vanillaNodeCache.get(otherCr.moj);
                            ClassNode ofcn = forgeNodeCache.get(otherCr.moj);
                            for (MethodRecord mr : otherCr.methods.values()) {
                                boolean coupled = false;
                                if (!mr.isAdded && ovcn != null) {
                                    MethodNode vmn = findMethod(ovcn, mr.srgName, mr.mojDesc);
                                    if (vmn != null && methodAccessesField(vmn, cr.moj, fr.srgName, oldMojDesc)) coupled = true;
                                }
                                if (!coupled && ofcn != null) {
                                    MethodNode fmn = findMethod(ofcn, mr.srgName, mr.mojDesc);
                                    if (fmn != null && methodAccessesField(fmn, cr.moj, fr.srgName, fr.forgeDescMoj)) coupled = true;
                                }
                                if (coupled) {
                                    ConflictEntry ce = conflicts.computeIfAbsent(mr.interKey(),
                                            k -> new ConflictEntry(mr.mojOwner, mr.interOwner, mr.srgName, mr.interName, mr.mojDesc, mr.interDesc));
                                    final String finalSrc = couplingSource;
                                    if (ce.sources.stream().noneMatch(s -> finalSrc.equals(s.source) && (cr.moj + "." + fr.srgName).equals(s.injectionPoint))) {
                                        ce.sources.add(new ConflictSource(
                                                couplingMod, false, couplingSource, "FIELD_DESC",
                                                cr.moj + "." + fr.srgName, couplingReason
                                        ));
                                    }
                                    ce.renderOnly = false;
                                    ce.active = true;
                                }
                            }
                        }
                    }
                }
            }

            // 4b) Cross-class added-method collision coupling check: if ANY Forge-added method (e.g.
            // PotionBrewing$Mix.<init>(4) or TagFile.remove) is marked conflict and skipped, couple ANY
            // method in ANY class whose Forge bytecode calls that skipped added method so no NoSuchMethodError remains.
            Set<String> skippedAddedGlobal = new LinkedHashSet<>();
            for (ClassRecord cr : data.classes.values()) {
                for (MethodRecord mr : cr.methods.values()) {
                    ConflictEntry ce = conflicts.get(mr.interKey());
                    if (mr.isAdded && ce != null && ce.active) {
                        skippedAddedGlobal.add(cr.moj + "#" + mr.srgName + mr.mojDesc);
                    }
                }
            }
            if (!skippedAddedGlobal.isEmpty()) {
                for (ClassRecord otherCr : data.classes.values()) {
                    ClassNode fcn = forgeNodeCache.get(otherCr.moj);
                    if (fcn == null) continue;
                    for (MethodRecord mr : otherCr.methods.values()) {
                        ConflictEntry existingCe = conflicts.get(mr.interKey());
                        if (existingCe != null && existingCe.active) continue;
                        MethodNode fmn = findMethod(fcn, mr.srgName, mr.mojDesc);
                        String hit = findReferencedMethod(fmn, skippedAddedGlobal);
                        if (hit != null) {
                            ConflictEntry ce = conflicts.computeIfAbsent(mr.interKey(),
                                    k -> new ConflictEntry(mr.mojOwner, mr.interOwner, mr.srgName, mr.interName, mr.mojDesc, mr.interDesc));
                            ce.sources.add(new ConflictSource(
                                    "artynis:method_coupling", false, "method_coupling", "ADDED_METHOD_REF",
                                    hit, "References conflicting Forge-added method " + hit
                            ));
                            ce.renderOnly = false;
                            ce.active = true;
                            anyCoupled = true;
                        }
                    }
                }
            }

            // 4c) Anonymous-class val$ coupling check
            for (ClassRecord cr : data.classes.values()) {
                if (!isAnonymousClassName(cr.moj)) continue;
                boolean anyActiveConflict = cr.methods.values().stream()
                        .anyMatch(mr -> { ConflictEntry ce = conflicts.get(mr.interKey()); return ce != null && ce.active; });
                if (!anyActiveConflict) continue;
                boolean hasValField = cr.addedFields.values().stream().anyMatch(f -> f.srgName.startsWith("val$"));
                if (!hasValField) continue;
                for (MethodRecord mr : cr.methods.values()) {
                    ConflictEntry existingCe = conflicts.get(mr.interKey());
                    if (existingCe != null && existingCe.active) continue;
                    ConflictEntry ce = conflicts.computeIfAbsent(mr.interKey(),
                            k -> new ConflictEntry(mr.mojOwner, mr.interOwner, mr.srgName, mr.interName, mr.mojDesc, mr.interDesc));
                    ce.sources.add(new ConflictSource(
                            "artynis:anon_val_coupling", false, "anon_val_coupling", "ANON_VAL_FIELD",
                            cr.moj, "Anonymous class shares captured val$ fields with conflicting method"
                    ));
                    ce.renderOnly = false;
                    ce.active = true;
                    anyCoupled = true;
                }
            }

            // 4d) ACC_STATIC modifier-change coupling check (e.g. AbstractFurnaceBlockEntity.canBurn/burn changed
            // static->instance in Forge while conflicting serverTick stays vanilla and invokes them with INVOKESTATIC).
            for (Map.Entry<String, MethodRecord> se : staticChangedMethods.entrySet()) {
                String targetMojKey = se.getKey();
                MethodRecord targetMr = se.getValue();
                Set<String> singleTarget = Set.of(targetMojKey);
                ConflictEntry targetCe = conflicts.get(targetMr.interKey());
                boolean targetActiveConflict = targetCe != null && targetCe.active;

                if (!targetActiveConflict) {
                    boolean isPriv = staticChangedIsPrivate.getOrDefault(targetMojKey, false);
                    String topPrefix = targetMr.mojOwner.contains("$")
                            ? targetMr.mojOwner.substring(0, targetMr.mojOwner.indexOf('$')) : targetMr.mojOwner;
                    Collection<String> candidateCallers = isPriv
                            ? vanillaBytes.keySet().stream().filter(c -> c.equals(topPrefix) || c.startsWith(topPrefix + "$")).toList()
                            : vanillaBytes.keySet();
                    String keptVanillaCaller = null;
                    for (String callerCls : candidateCallers) {
                        ClassNode cvcn = vanillaNodeCache.computeIfAbsent(callerCls, c -> readClassNode(vanillaBytes.get(c)));
                        if (cvcn == null) continue;
                        ClassRecord callerCr = data.classes.get(callerCls);
                        for (MethodNode cvmn : cvcn.methods) {
                            MethodRecord callerMr = callerCr != null ? callerCr.methods.get(cvmn.name + cvmn.desc) : null;
                            boolean callerKeptVanilla = (callerMr == null);
                            if (!callerKeptVanilla) {
                                ConflictEntry callerCe = conflicts.get(callerMr.interKey());
                                callerKeptVanilla = (callerCe != null && callerCe.active);
                            }
                            if (!callerKeptVanilla) continue;
                            if (findReferencedMethod(cvmn, singleTarget) != null) {
                                keptVanillaCaller = callerCls + "#" + cvmn.name + cvmn.desc;
                                break;
                            }
                        }
                        if (keptVanillaCaller != null) break;
                    }
                    if (keptVanillaCaller != null) {
                        ConflictEntry ce = conflicts.computeIfAbsent(targetMr.interKey(),
                                k -> new ConflictEntry(targetMr.mojOwner, targetMr.interOwner, targetMr.srgName, targetMr.interName, targetMr.mojDesc, targetMr.interDesc));
                        ce.sources.add(new ConflictSource(
                                "artynis:static_modifier_coupling", false, "static_modifier_coupling", "ACC_STATIC",
                                keptVanillaCaller,
                                "Forge changed ACC_STATIC on " + targetMojKey + " while kept-vanilla caller " + keptVanillaCaller + " invokes it with vanilla staticness"
                        ));
                        ce.renderOnly = false;
                        ce.active = true;
                        anyCoupled = true;
                    }
                } else {
                    // Reverse check: target stays vanilla staticness, so any replace/add method invoking it with Forge staticness must also be conflict
                    for (ClassRecord callerCr : data.classes.values()) {
                        ClassNode cfcn = forgeNodeCache.get(callerCr.moj);
                        if (cfcn == null) continue;
                        for (MethodRecord callerMr : callerCr.methods.values()) {
                            ConflictEntry cCe = conflicts.get(callerMr.interKey());
                            if (cCe != null && cCe.active) continue;
                            MethodNode cfmn = findMethod(cfcn, callerMr.srgName, callerMr.mojDesc);
                            if (findReferencedMethod(cfmn, singleTarget) != null) {
                                ConflictEntry ce = conflicts.computeIfAbsent(callerMr.interKey(),
                                        k -> new ConflictEntry(callerMr.mojOwner, callerMr.interOwner, callerMr.srgName, callerMr.interName, callerMr.mojDesc, callerMr.interDesc));
                                ce.sources.add(new ConflictSource(
                                        "artynis:static_modifier_coupling", false, "static_modifier_coupling", "ACC_STATIC",
                                        targetMojKey,
                                        "Calls " + targetMojKey + " with Forge ACC_STATIC while target keeps vanilla ACC_STATIC due to conflict"
                                ));
                                ce.renderOnly = false;
                                ce.active = true;
                                anyCoupled = true;
                            }
                        }
                    }
                }
            }
        }

        // 4e) Dead vanilla private synthetic lambdas calling active superseded_vanilla_methods
        // (e.g. LootDataManager#method_51195 replaced by Forge's lambda$scheduleElementParse$4 while LootDataType#method_51204 was superseded).
        Set<String> activeSupersededMojTargets = new HashSet<>();
        for (ClassRecord cr : data.classes.values()) {
            if (cr.removedVanillaMethodsForChangedFields.isEmpty()) continue;
            boolean hasConflictField = cr.changedFields.values().stream().anyMatch(f -> "conflict".equals(f.action));
            if (hasConflictField) continue;
            ClassNode vcn = vanillaNodeCache.get(cr.moj);
            if (vcn == null) continue;
            for (MethodNode vmn : vcn.methods) {
                String iSig = srgToInter.mapMethodName(cr.moj, vmn.name, vmn.desc) + srgToInter.mapMethodDesc(vmn.desc);
                if (cr.removedVanillaMethodsForChangedFields.contains(iSig)) {
                    activeSupersededMojTargets.add(cr.moj + "#" + vmn.name + vmn.desc);
                }
            }
        }
        if (!activeSupersededMojTargets.isEmpty()) {
            for (ClassRecord cr : data.classes.values()) {
                boolean hasConflictField = cr.changedFields.values().stream().anyMatch(f -> "conflict".equals(f.action));
                if (hasConflictField) continue;
                ClassNode vcn = vanillaNodeCache.get(cr.moj);
                ClassNode fcn = forgeNodeCache.get(cr.moj);
                if (vcn == null || fcn == null) continue;
                for (MethodNode vmn : vcn.methods) {
                    int privSynth = Opcodes.ACC_PRIVATE | Opcodes.ACC_SYNTHETIC;
                    if ((vmn.access & privSynth) != privSynth) continue;
                    if (findMethod(fcn, vmn.name, vmn.desc) != null) continue;
                    if (findReferencedMethod(vmn, activeSupersededMojTargets) == null) continue;
                    // Verify no kept-vanilla method in the same class still calls this dead lambda
                    Set<String> selfSig = Set.of(cr.moj + "#" + vmn.name + vmn.desc);
                    boolean stillUsedByKeptVanilla = false;
                    for (MethodNode otherVmn : vcn.methods) {
                        if (otherVmn == vmn) continue;
                        MethodRecord omr = cr.methods.get(otherVmn.name + otherVmn.desc);
                        boolean keptVanilla = (omr == null);
                        if (!keptVanilla) {
                            ConflictEntry oce = conflicts.get(omr.interKey());
                            keptVanilla = (oce != null && oce.active);
                        }
                        if (keptVanilla && findReferencedMethod(otherVmn, selfSig) != null) {
                            stillUsedByKeptVanilla = true;
                            break;
                        }
                    }
                    if (!stillUsedByKeptVanilla) {
                        String iSig = srgToInter.mapMethodName(cr.moj, vmn.name, vmn.desc) + srgToInter.mapMethodDesc(vmn.desc);
                        cr.removedVanillaMethodsForChangedFields.add(iSig);
                    }
                }
            }
        }

        // Apply active conflict actions onto manifest methods
        int replaceMethods = 0, addMethods = 0, conflictMethods = 0;
        for (ClassRecord cr : data.classes.values()) {
            for (MethodRecord mr : cr.methods.values()) {
                ConflictEntry ce = conflicts.get(mr.interKey());
                if (ce != null && ce.active) {
                    mr.action = "conflict";
                    conflictMethods++;
                } else if (mr.isAdded) {
                    mr.action = "add";
                    addMethods++;
                } else {
                    mr.action = "replace";
                    replaceMethods++;
                }
            }
        }

        // Check every hunk has at least one owner
        int unownedHunks = 0;
        Map<String, Integer> hunkKindCounts = new TreeMap<>();
        for (HunkRecord hr : data.hunks) {
            if (hr.owners.isEmpty()) unownedHunks++;
            for (HunkOwner o : hr.owners) hunkKindCounts.merge(o.kind, 1, Integer::sum);
        }

        // ==================== WRITE patches/manifest.json ====================
        Gson gson = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

        JsonObject manifestRoot = new JsonObject();
        JsonObject summary = new JsonObject();
        summary.addProperty("minecraft_version", "1.20.1");
        summary.addProperty("forge_version", "47.4.32");
        summary.addProperty("fabric_loader_version", "0.20.1");
        summary.addProperty("fabric_api_version", "0.92.13+1.20.1");
        summary.addProperty("patch_files", data.patchFiles);
        summary.addProperty("total_hunks", data.hunks.size());
        summary.addProperty("unowned_hunks", unownedHunks);
        summary.addProperty("added_classes", data.addedClasses.size());
        summary.addProperty("affected_classes", data.classes.size());
        summary.addProperty("modified_vanilla_methods", replaceMethods + conflictMethods);
        summary.addProperty("replace_methods", replaceMethods);
        summary.addProperty("conflict_methods", conflictMethods);
        summary.addProperty("added_methods", addMethods);
        summary.addProperty("access_transformers", data.accessTransformers.size());
        summary.addProperty("coremod_scripts", data.coremods.size());
        summary.addProperty("runtime_enum_extender_classes", data.runtimeEnumExtenders.size());
        summary.addProperty("object_holder_definalize_classes", data.objectHolderDefinalizes.size());
        summary.addProperty("capability_token_subclass_classes", data.capabilityTokenSubclasses.size());
        summary.addProperty("event_access_transformer_classes", data.eventAccessTransformerClasses.size());
        summary.addProperty("event_subclass_transformer_classes", data.eventSubclassTransformerClasses.size());
        manifestRoot.add("summary", summary);

        JsonArray addedClsArr = new JsonArray();
        List<AddedClassRecord> sortedAddedCls = new ArrayList<>(data.addedClasses.values());
        sortedAddedCls.sort(Comparator.comparing(a -> a.moj));
        for (AddedClassRecord acr : sortedAddedCls) {
            JsonObject o = new JsonObject();
            o.addProperty("moj", acr.moj);
            o.addProperty("inter", acr.inter);
            o.addProperty("action", "add");
            o.addProperty("patch_file", acr.patchFile);
            JsonArray hids = new JsonArray();
            acr.hunkIds.forEach(hids::add);
            o.add("hunk_ids", hids);
            addedClsArr.add(o);
        }
        manifestRoot.add("added_classes", addedClsArr);

        JsonArray classesArr = new JsonArray();
        List<ClassRecord> sortedClasses = new ArrayList<>(data.classes.values());
        sortedClasses.sort(Comparator.comparing(c -> c.moj));
        for (ClassRecord cr : sortedClasses) {
            JsonObject co = new JsonObject();
            co.addProperty("moj", cr.moj);
            co.addProperty("inter", cr.inter);
            if (cr.accessChanged) co.addProperty("forge_access", cr.forgeAccess);
            if (cr.signatureChanged) co.addProperty("copy_signature", true);

            if (cr.superForgeInter != null) {
                JsonObject sc = new JsonObject();
                sc.addProperty("vanilla_super_inter", cr.superVanillaInter);
                sc.addProperty("forge_super_moj", cr.superForgeMoj);
                sc.addProperty("forge_super_inter", cr.superForgeInter);
                sc.addProperty("action", "replace");
                JsonArray hids = new JsonArray();
                cr.superHunkIds.forEach(hids::add);
                sc.add("hunk_ids", hids);
                co.add("super_change", sc);
            }

            if (!cr.addedInterfaces.isEmpty()) {
                JsonArray ia = new JsonArray();
                for (Map.Entry<String, LinkedHashSet<String>> ie : cr.addedInterfaces.entrySet()) {
                    JsonObject io = new JsonObject();
                    io.addProperty("moj", ie.getKey());
                    io.addProperty("inter", mappings.mapClass(ie.getKey()));
                    io.addProperty("action", "add");
                    JsonArray hids = new JsonArray();
                    ie.getValue().forEach(hids::add);
                    io.add("hunk_ids", hids);
                    ia.add(io);
                }
                co.add("added_interfaces", ia);
            }

            if (!cr.addedFields.isEmpty()) {
                JsonArray fa = new JsonArray();
                List<FieldRecord> flist = new ArrayList<>(cr.addedFields.values());
                flist.sort(Comparator.comparing(f -> f.srgName));
                for (FieldRecord fr : flist) {
                    JsonObject fo = new JsonObject();
                    fo.addProperty("srg", fr.srgName);
                    fo.addProperty("inter", fr.interName);
                    fo.addProperty("desc_moj", fr.forgeDescMoj);
                    fo.addProperty("desc_inter", fr.forgeDescInter);
                    fo.addProperty("action", fr.action);
                    JsonArray hids = new JsonArray();
                    fr.hunkIds.forEach(hids::add);
                    fo.add("hunk_ids", hids);
                    fa.add(fo);
                }
                co.add("added_fields", fa);
            }

            if (!cr.changedFields.isEmpty()) {
                JsonArray cfa = new JsonArray();
                List<FieldRecord> flist = new ArrayList<>(cr.changedFields.values());
                flist.sort(Comparator.comparing(f -> f.srgName));
                for (FieldRecord fr : flist) {
                    JsonObject fo = new JsonObject();
                    fo.addProperty("srg", fr.srgName);
                    fo.addProperty("inter", fr.interName);
                    fo.addProperty("vanilla_desc_inter", fr.vanillaDescInter);
                    fo.addProperty("forge_desc_inter", fr.forgeDescInter);
                    fo.addProperty("action", fr.action);
                    JsonArray hids = new JsonArray();
                    fr.hunkIds.forEach(hids::add);
                    fo.add("hunk_ids", hids);
                    cfa.add(fo);
                }
                co.add("changed_fields", cfa);
            }

            if (!cr.removedVanillaMethodsForChangedFields.isEmpty()) {
                JsonArray rma = new JsonArray();
                cr.removedVanillaMethodsForChangedFields.forEach(rma::add);
                co.add("superseded_vanilla_methods", rma);
            }

            if (!cr.methods.isEmpty()) {
                JsonArray ma = new JsonArray();
                List<MethodRecord> mlist = new ArrayList<>(cr.methods.values());
                mlist.sort(Comparator.comparing((MethodRecord m) -> m.srgName).thenComparing(m -> m.mojDesc));
                for (MethodRecord mr : mlist) {
                    JsonObject mo = new JsonObject();
                    mo.addProperty("srg", mr.srgName);
                    mo.addProperty("inter", mr.interName);
                    mo.addProperty("desc_moj", mr.mojDesc);
                    mo.addProperty("desc_inter", mr.interDesc);
                    mo.addProperty("kind", mr.kind);
                    mo.addProperty("source", mr.source);
                    mo.addProperty("action", mr.action);
                    if (!mr.coremodIds.isEmpty()) {
                        JsonArray cids = new JsonArray();
                        mr.coremodIds.forEach(cids::add);
                        mo.add("coremod_ids", cids);
                    }
                    if (!mr.isAdded) {
                        mo.addProperty("vanilla_returns", mr.vanillaReturnCount);
                        mo.addProperty("forge_returns", mr.forgeReturnCount);
                    }
                    JsonArray hids = new JsonArray();
                    mr.hunkIds.forEach(hids::add);
                    mo.add("hunk_ids", hids);
                    ma.add(mo);
                }
                co.add("methods", ma);
            }

            if (!cr.widenedMethods.isEmpty()) {
                JsonArray wma = new JsonArray();
                List<WidenedMemberRecord> wlist = new ArrayList<>(cr.widenedMethods.values());
                wlist.sort(Comparator.comparing((WidenedMemberRecord w) -> w.srg).thenComparing(w -> w.descMoj));
                for (WidenedMemberRecord wm : wlist) {
                    JsonObject wo = new JsonObject();
                    wo.addProperty("srg", wm.srg);
                    wo.addProperty("inter", wm.inter);
                    wo.addProperty("desc_moj", wm.descMoj);
                    wo.addProperty("desc_inter", wm.descInter);
                    wo.addProperty("forge_access", wm.forgeAccess);
                    wo.addProperty("action", "replace");
                    wma.add(wo);
                }
                co.add("widened_methods", wma);
            }

            if (!cr.widenedFields.isEmpty()) {
                JsonArray wfa = new JsonArray();
                List<WidenedMemberRecord> wlist = new ArrayList<>(cr.widenedFields.values());
                wlist.sort(Comparator.comparing((WidenedMemberRecord w) -> w.srg).thenComparing(w -> w.descMoj));
                for (WidenedMemberRecord wf : wlist) {
                    JsonObject wo = new JsonObject();
                    wo.addProperty("srg", wf.srg);
                    wo.addProperty("inter", wf.inter);
                    wo.addProperty("desc_moj", wf.descMoj);
                    wo.addProperty("desc_inter", wf.descInter);
                    wo.addProperty("forge_access", wf.forgeAccess);
                    wo.addProperty("action", "replace");
                    wfa.add(wo);
                }
                co.add("widened_fields", wfa);
            }
            classesArr.add(co);
        }
        manifestRoot.add("classes", classesArr);

        JsonArray atArr = new JsonArray();
        for (AtRecord at : data.accessTransformers) {
            JsonObject ao = new JsonObject();
            ao.addProperty("raw", at.raw);
            ao.addProperty("modifier", at.modifier);
            ao.addProperty("moj_class", at.mojClass);
            ao.addProperty("inter_class", at.interClass);
            ao.addProperty("member_kind", at.memberKind);
            if (at.srgMember != null) {
                ao.addProperty("srg_member", at.srgMember);
                ao.addProperty("inter_member", at.interMember);
            }
            if (at.mojDesc != null) {
                ao.addProperty("desc_moj", at.mojDesc);
                ao.addProperty("desc_inter", at.interDesc);
            }
            ao.addProperty("action", "replace");
            atArr.add(ao);
        }
        manifestRoot.add("access_transformers", atArr);

        // D17 launch-time transforms section
        JsonObject ltObj = new JsonObject();
        JsonArray cmArr = new JsonArray();
        for (CoreModManifestRecord cm : data.coremods) {
            JsonObject cmo = new JsonObject();
            cmo.addProperty("id", cm.id);
            cmo.addProperty("script", cm.script);
            cmo.addProperty("action", "replace");
            JsonArray tArr = new JsonArray();
            for (CoreModTargetRecord tr : cm.targets) {
                JsonObject to = new JsonObject();
                to.addProperty("moj", tr.moj);
                to.addProperty("inter", tr.inter);
                to.addProperty("present_in_mc", tr.presentInMc);
                JsonArray mArr = new JsonArray();
                tr.methods.forEach(mArr::add);
                to.add("methods", mArr);
                tArr.add(to);
            }
            cmo.add("targets", tArr);
            cmArr.add(cmo);
        }
        ltObj.add("coremods", cmArr);

        JsonArray enumArr = new JsonArray();
        for (EnumExtenderManifestRecord er : data.runtimeEnumExtenders) {
            JsonObject eo = new JsonObject();
            eo.addProperty("moj", er.moj);
            eo.addProperty("inter", er.inter);
            JsonArray cma = new JsonArray();
            er.createMethods.forEach(cma::add);
            eo.add("create_methods", cma);
            eo.addProperty("action", "replace");
            enumArr.add(eo);
        }
        ltObj.add("runtime_enum_extender", enumArr);

        JsonArray ohArr = new JsonArray();
        for (ObjectHolderManifestRecord oh : data.objectHolderDefinalizes) {
            JsonObject oho = new JsonObject();
            oho.addProperty("moj", oh.moj);
            oho.addProperty("inter", oh.inter);
            oho.addProperty("scope", oh.scope);
            oho.addProperty("field_count", oh.fieldCount);
            oho.addProperty("action", "replace");
            ohArr.add(oho);
        }
        ltObj.add("object_holder_definalize", ohArr);

        JsonArray capArr = new JsonArray();
        for (CapabilityTokenManifestRecord ct : data.capabilityTokenSubclasses) {
            JsonObject cto = new JsonObject();
            cto.addProperty("moj", ct.moj);
            cto.addProperty("inter", ct.inter);
            cto.addProperty("action", "replace");
            capArr.add(cto);
        }
        ltObj.add("capability_token_subclass", capArr);

        JsonObject ebObj = new JsonObject();
        JsonArray eatArr = new JsonArray();
        data.eventAccessTransformerClasses.forEach(eatArr::add);
        ebObj.add("event_access_transformer", eatArr);
        JsonArray estArr = new JsonArray();
        data.eventSubclassTransformerClasses.forEach(estArr::add);
        ebObj.add("event_subclass_transformer", estArr);
        ebObj.addProperty("action", "replace");
        ltObj.add("event_bus_transforms", ebObj);

        manifestRoot.add("launch_transforms", ltObj);

        JsonArray hunksArr = new JsonArray();
        for (HunkRecord hr : data.hunks) {
            JsonObject ho = new JsonObject();
            ho.addProperty("id", hr.id);
            ho.addProperty("patch_file", hr.patchFile);
            ho.addProperty("hunk_index", hr.hunkIndex);
            ho.addProperty("old_start", hr.oldStart);
            ho.addProperty("old_count", hr.oldCount);
            ho.addProperty("new_start", hr.newStart);
            ho.addProperty("new_count", hr.newCount);
            ho.addProperty("add_only", hr.addOnly);
            JsonArray oa = new JsonArray();
            for (HunkOwner own : hr.owners) {
                JsonObject oo = new JsonObject();
                oo.addProperty("kind", own.kind);
                oo.addProperty("ref", own.ref);
                oo.addProperty("detail", own.detail);
                oa.add(oo);
            }
            ho.add("owners", oa);
            hunksArr.add(ho);
        }
        manifestRoot.add("hunks", hunksArr);

        Files.createDirectories(OUT_MANIFEST.getParent());
        Files.writeString(OUT_MANIFEST, gson.toJson(manifestRoot), StandardCharsets.UTF_8);

        // ==================== WRITE patches/conflicts.json ====================
        List<ConflictEntry> sortedConflicts = new ArrayList<>(conflicts.values());
        sortedConflicts.sort(Comparator.comparing((ConflictEntry c) -> c.mojOwner)
                .thenComparing(c -> c.srgName)
                .thenComparing(c -> c.mojDesc));

        int activeConflictsCount = 0, renderOnlyConflictsCount = 0;
        JsonArray confArr = new JsonArray();
        for (ConflictEntry ce : sortedConflicts) {
            if (ce.active) activeConflictsCount++;
            if (ce.renderOnly) renderOnlyConflictsCount++;
            JsonObject co = new JsonObject();
            co.addProperty("method_inter", ce.interKey());
            co.addProperty("moj_class", ce.mojOwner);
            co.addProperty("inter_class", ce.interOwner);
            co.addProperty("srg_method", ce.srgName);
            co.addProperty("inter_method", ce.interName);
            co.addProperty("desc_moj", ce.mojDesc);
            co.addProperty("desc_inter", ce.interDesc);
            co.addProperty("active", ce.active);
            co.addProperty("render_only", ce.renderOnly);
            co.addProperty("has_render_conflict", ce.hasRenderConflict);

            Set<String> mods = new LinkedHashSet<>();
            Set<String> reasons = new LinkedHashSet<>();
            JsonArray srcs = new JsonArray();
            for (ConflictSource s : ce.sources) {
                mods.add(s.mod);
                reasons.add(s.reason);
                JsonObject so = new JsonObject();
                so.addProperty("mod", s.mod);
                so.addProperty("render_mod", s.renderMod);
                so.addProperty("source", s.source);
                so.addProperty("annotation", s.annotation);
                so.addProperty("injection_point", s.injectionPoint);
                so.addProperty("reason", s.reason);
                srcs.add(so);
            }
            JsonArray modsArr = new JsonArray();
            mods.forEach(modsArr::add);
            co.add("mods", modsArr);
            co.addProperty("reason_summary", String.join(" | ", reasons));
            co.add("details", srcs);
            confArr.add(co);
        }

        JsonObject confRoot = new JsonObject();
        JsonObject confSummary = new JsonObject();
        confSummary.addProperty("total_entries", sortedConflicts.size());
        confSummary.addProperty("active_conflicts", activeConflictsCount);
        confSummary.addProperty("render_only_conflicts", renderOnlyConflictsCount);
        confRoot.add("summary", confSummary);
        confRoot.add("conflicts", confArr);
        Files.writeString(OUT_CONFLICTS, gson.toJson(confRoot), StandardCharsets.UTF_8);

        // ==================== WRITE RETURN-COUNT + RETURN/TAIL ANALYSIS (Criterion 5) ====================
        Files.createDirectories(OUT_ANALYSIS_DIR);
        Map<String, List<OverlapRow>> retTailByMethod = new LinkedHashMap<>();
        for (OverlapRow r : overlapRows) {
            if (!r.targetsReturnOrTail) continue;
            MethodRecord mr = data.modifiedVanillaMethodsByInter.get(r.methodKey);
            if (mr == null) continue;
            if (mr.vanillaReturnCount != mr.forgeReturnCount) {
                retTailByMethod.computeIfAbsent(r.methodKey, k -> new ArrayList<>()).add(r);
            }
        }
        JsonArray retArr = new JsonArray();
        List<String> retKeys = new ArrayList<>(retTailByMethod.keySet());
        Collections.sort(retKeys);
        int retReplaceNonRender = 0, retAllNonRender = 0;
        for (String k : retKeys) {
            MethodRecord mr = data.modifiedVanillaMethodsByInter.get(k);
            List<OverlapRow> list = retTailByMethod.get(k);
            boolean hasNonRender = list.stream().anyMatch(r -> !r.isRenderMod);
            if (hasNonRender) {
                retAllNonRender++;
                if ("replace".equals(mr.action)) retReplaceNonRender++;
            }
            JsonObject o = new JsonObject();
            o.addProperty("method_inter", k);
            o.addProperty("moj_class", mr.mojOwner);
            o.addProperty("srg_method", mr.srgName);
            o.addProperty("desc_inter", mr.interDesc);
            o.addProperty("action", mr.action);
            o.addProperty("vanilla_returns", mr.vanillaReturnCount);
            o.addProperty("forge_returns", mr.forgeReturnCount);
            o.addProperty("delta", mr.forgeReturnCount - mr.vanillaReturnCount);
            o.addProperty("has_non_render_mod", hasNonRender);
            JsonArray injArr = new JsonArray();
            for (OverlapRow r : list) {
                JsonObject io = new JsonObject();
                io.addProperty("mod", r.modSlug);
                io.addProperty("render_mod", r.isRenderMod);
                io.addProperty("mixin_class", r.mixinClass);
                io.addProperty("annotation", r.annotationType);
                io.addProperty("injection_point", r.injectionPoint);
                io.addProperty("static_verdict", r.verdict);
                injArr.add(io);
            }
            o.add("injections", injArr);
            retArr.add(o);
        }
        JsonObject retRoot = new JsonObject();
        JsonObject retSum = new JsonObject();
        retSum.addProperty("total_methods", retKeys.size());
        retSum.addProperty("methods_with_non_render_mod", retAllNonRender);
        retSum.addProperty("replace_methods_with_non_render_mod", retReplaceNonRender);
        retRoot.add("summary", retSum);
        retRoot.add("methods", retArr);
        Files.writeString(OUT_RETURN_CHANGES, gson.toJson(retRoot), StandardCharsets.UTF_8);

        // Save static overlap table for Step 4 comparison against real Mixin Audit
        JsonArray ovArr = new JsonArray();
        for (OverlapRow r : overlapRows) {
            JsonObject o = new JsonObject();
            o.addProperty("method_inter", r.methodKey);
            o.addProperty("moj_class", r.mojOwner);
            o.addProperty("srg_method", r.srgName);
            o.addProperty("mod", r.modSlug);
            o.addProperty("render_mod", r.isRenderMod);
            o.addProperty("mixin_class", r.mixinClass);
            o.addProperty("annotation", r.annotationType);
            o.addProperty("injection_point", r.injectionPoint);
            o.addProperty("verdict", r.verdict);
            o.addProperty("detail", r.detail);
            ovArr.add(o);
        }
        Files.writeString(OUT_STATIC_OVERLAP, gson.toJson(ovArr), StandardCharsets.UTF_8);

        System.out.printf("ManifestGenerator finished in %dms%n", System.currentTimeMillis() - t0);
        System.out.printf("  Patches=%d, Hunks=%d (unowned=%d)%n", data.patchFiles, data.hunks.size(), unownedHunks);
        System.out.printf("  Hunk owner kinds: %s%n", hunkKindCounts);
        System.out.printf("  Classes=%d, AddedClasses=%d, ATs=%d%n", data.classes.size(), data.addedClasses.size(), data.accessTransformers.size());
        System.out.printf("  Methods: modified=%d (replace=%d, conflict=%d), added=%d%n",
                replaceMethods + conflictMethods, replaceMethods, conflictMethods, addMethods);
        System.out.printf("  Conflicts: total=%d (active=%d, render_only=%d)%n",
                sortedConflicts.size(), activeConflictsCount, renderOnlyConflictsCount);
        System.out.printf("  Return-count changed methods with RETURN/TAIL injections: total=%d (non_render=%d, replace+non_render=%d)%n",
                retKeys.size(), retAllNonRender, retReplaceNonRender);
    }

    private static Path resolveCachedModPath(String rawPath, Path fallbackDir) {
        if (rawPath != null && !rawPath.isBlank()) {
            Path direct = Paths.get(rawPath);
            if (Files.exists(direct)) return direct;
            String normalized = rawPath.replace('\\', '/');
            int slash = normalized.lastIndexOf('/');
            String baseName = slash >= 0 ? normalized.substring(slash + 1) : normalized;
            Path fallback = fallbackDir.resolve(baseName);
            if (Files.exists(fallback)) return fallback;
        }
        return Paths.get(rawPath);
    }
}
