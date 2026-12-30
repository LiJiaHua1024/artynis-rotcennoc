import com.google.gson.*;
import cpw.mods.modlauncher.serviceapi.ILaunchPluginService;
import net.minecraftforge.coremod.CoreMod;
import net.minecraftforge.coremod.CoreModTracker;
import net.minecraftforge.coremod.api.ASMAPI;
import net.minecraftforge.fml.common.asm.CapabilityTokenSubclass;
import net.minecraftforge.fml.common.asm.ObjectHolderDefinalize;
import net.minecraftforge.fml.common.asm.RuntimeEnumExtender;
import net.minecraftforge.forgespi.coremod.ICoreModFile;
import org.objectweb.asm.*;
import org.objectweb.asm.commons.Remapper;
import org.objectweb.asm.tree.*;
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
 * Stage 3 Question Splitter (Task 28: tasks/28-question-split.md).
 *
 * Extracts changes primarily from Forge 47.4.32 source patches (662 .java.patch files, 1,938 hunks),
 * cross-checks against Vanilla & Forge 1.20.1 bytecode jars and D17 launch transforms,
 * collapses lambdas and anonymous/local/synthetic inner classes into their outer vanilla methods,
 * applies D7 Supp 2 & D17 (added symbols, ATs, coremods do not form standalone questions),
 * merges questions sharing Forge-added fields, methods, or superclasses per D7,
 * computes acyclic question dependencies, landing mode (from patches/conflicts.json), and 3-tier difficulty,
 * and writes deterministic JSON output to verifier/split/questions.json.
 */
public final class QuestionSplitter {

    static final Path ROOT = Paths.get(System.getProperty("artynis.root", ".")).toAbsolutePath().normalize();
    static final Path CACHE = ROOT.resolve(".cache");
    static final Path OUT_DIR = Paths.get(System.getProperty("artynis.split.out", ROOT.resolve("verifier/split").toString()))
            .toAbsolutePath().normalize();

    static final Path MOJANG_MAP = CACHE.resolve("forge-client/libraries/net/minecraft/client/1.20.1-20230612.114412/client-1.20.1-20230612.114412-mappings.txt");
    static final Path MCP_CONFIG_ZIP = CACHE.resolve("downloads/mcp_config-1.20.1-20230612.114412.zip");
    static final Path INTERMEDIARY_JAR = CACHE.resolve("downloads/intermediary-1.20.1-v2.jar");
    static final Path VANILLA_SRG_CLIENT_JAR = CACHE.resolve("forge-client/libraries/net/minecraft/client/1.20.1-20230612.114412/client-1.20.1-20230612.114412-srg.jar");
    static final Path VANILLA_SRG_SERVER_JAR = CACHE.resolve("forge-server/libraries/net/minecraft/server/1.20.1-20230612.114412/server-1.20.1-20230612.114412-srg.jar");
    static final Path FORGE_PATCHED_JAR = CACHE.resolve("forge-client/libraries/net/minecraftforge/forge/1.20.1-47.4.32/forge-1.20.1-47.4.32-client.jar");
    static final Path FORGE_USERDEV_JAR = CACHE.resolve("downloads/forge-1.20.1-47.4.32-userdev.jar");
    static final Path FORGE_UNIVERSAL_JAR = CACHE.resolve("downloads/forge-1.20.1-47.4.32-universal.jar");
    static final Path CONFLICTS_PATH = ROOT.resolve("patches/conflicts.json");

    static final Pattern HUNK_HEADER = Pattern.compile("^@@ -(\\d+)(?:,(\\d+))? \\+(\\d+)(?:,(\\d+))? @@.*");
    static final Pattern PARAM_RENAME_RE = Pattern.compile("\\bp_\\d+_\\b");
    static final Pattern TYPE_DECL_HEADER = Pattern.compile(
            "^(?:public|protected|private|abstract|final|static|sealed|non-sealed|strictfp|\\s)*\\b(class|interface|enum)\\s+([A-Za-z0-9_$]+)\\b[^;]*$"
    );
    static final Pattern RECORD_DECL_HEADER = Pattern.compile(
            "^(?:public|protected|private|final|static|\\s)*\\brecord\\s+([A-Za-z0-9_$]+)\\s*\\("
    );

    static final Set<String> OBJECT_METHODS = Set.of(
            "equals(Ljava/lang/Object;)Z",
            "hashCode()I",
            "toString()Ljava/lang/String;",
            "clone()Ljava/lang/Object;",
            "finalize()V"
    );

    // ==================== MAPPINGS ====================

    static final class MappingTable {
        final Map<String, String> obfToMoj = new HashMap<>();
        final Map<String, String> mojToObf = new HashMap<>();
        final Map<String, String> obfToInter = new HashMap<>();
        final Map<String, String> interToMoj = new HashMap<>();
        final Map<String, String> mojToInter = new HashMap<>();

        final Map<String, Map<String, String>> obfFieldToSrg = new HashMap<>();
        final Map<String, Map<String, String>> obfFieldToInter = new HashMap<>();
        final Map<String, Map<String, String>> obfFieldToMojName = new HashMap<>();
        final Map<String, Map<String, String>> mojSrgFieldToInter = new HashMap<>();
        final Map<String, Map<String, String>> mojSrgFieldToMojName = new HashMap<>();

        final Map<String, Map<String, String>> obfMethodToSrg = new HashMap<>();
        final Map<String, Map<String, String>> obfMethodToInter = new HashMap<>();
        final Map<String, Map<String, String>> mojMethodSigToMojName = new HashMap<>();
        final Map<String, Map<String, String>> mojSrgMethodToInter = new HashMap<>();

        final Map<String, List<String>> vanillaParents = new HashMap<>();

        void load(Map<String, ClassNode> vanillaNodes) throws IOException {
            Map<String, List<String[]>> rawProGuardMethods = new HashMap<>();
            try (BufferedReader br = Files.newBufferedReader(MOJANG_MAP, StandardCharsets.UTF_8)) {
                String curMojClass = null;
                String curObfClass = null;
                String line;
                while ((line = br.readLine()) != null) {
                    if (line.isEmpty() || line.startsWith("#")) continue;
                    if (!Character.isWhitespace(line.charAt(0))) {
                        int arrow = line.indexOf(" -> ");
                        if (arrow > 0 && line.endsWith(":")) {
                            curMojClass = line.substring(0, arrow).trim().replace('.', '/');
                            curObfClass = line.substring(arrow + 4, line.length() - 1).trim().replace('.', '/');
                            obfToMoj.put(curObfClass, curMojClass);
                            mojToObf.put(curMojClass, curObfClass);
                        }
                    } else if (curMojClass != null && curObfClass != null) {
                        String t = line.trim();
                        int arrow = t.indexOf(" -> ");
                        if (arrow < 0) continue;
                        String left = t.substring(0, arrow).trim();
                        String obfName = t.substring(arrow + 4).trim();
                        while (true) {
                            int colon = left.indexOf(':');
                            int firstSpace = left.indexOf(' ');
                            if (colon > 0 && (firstSpace < 0 || colon < firstSpace)
                                    && left.substring(0, colon).chars().allMatch(Character::isDigit)) {
                                left = left.substring(colon + 1);
                                continue;
                            }
                            break;
                        }
                        int paren = left.indexOf('(');
                        if (paren > 0) {
                            int rParen = left.indexOf(')', paren);
                            int sp = left.lastIndexOf(' ', paren);
                            if (sp > 0 && rParen >= paren) {
                                String retType = left.substring(0, sp).trim();
                                String mojMethodName = left.substring(sp + 1, paren).trim();
                                String argsStr = left.substring(paren + 1, rParen).trim();
                                rawProGuardMethods.computeIfAbsent(curObfClass, k -> new ArrayList<>())
                                        .add(new String[]{retType, mojMethodName, argsStr, obfName});
                            }
                        } else {
                            int sp = left.lastIndexOf(' ');
                            if (sp > 0) {
                                String mojFieldName = left.substring(sp + 1).trim();
                                obfFieldToMojName.computeIfAbsent(curObfClass, k -> new HashMap<>()).put(obfName, mojFieldName);
                            }
                        }
                    }
                }
            }

            try (ZipFile zf = new ZipFile(MCP_CONFIG_ZIP.toFile())) {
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

            try (ZipFile zf = new ZipFile(INTERMEDIARY_JAR.toFile())) {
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

            for (Map.Entry<String, String> e : obfToMoj.entrySet()) {
                String inter = obfToInter.get(e.getKey());
                if (inter != null) {
                    mojToInter.put(e.getValue(), inter);
                    interToMoj.put(inter, e.getValue());
                }
            }

            Remapper obfToMojRemapper = new Remapper() {
                @Override public String map(String internalName) { return obfToMoj.getOrDefault(internalName, internalName); }
            };

            for (Map.Entry<String, Map<String, String>> ce : obfFieldToInter.entrySet()) {
                String obfClass = ce.getKey();
                String mojClass = obfToMoj.getOrDefault(obfClass, obfClass);
                Map<String, String> srgMap = obfFieldToSrg.getOrDefault(obfClass, Collections.emptyMap());
                Map<String, String> mojNames = obfFieldToMojName.getOrDefault(obfClass, Collections.emptyMap());
                Map<String, String> tInter = mojSrgFieldToInter.computeIfAbsent(mojClass, k -> new HashMap<>());
                Map<String, String> tMoj = mojSrgFieldToMojName.computeIfAbsent(mojClass, k -> new HashMap<>());
                for (Map.Entry<String, String> fe : ce.getValue().entrySet()) {
                    String obfField = fe.getKey();
                    String srgField = srgMap.getOrDefault(obfField, obfField);
                    tInter.put(srgField, fe.getValue());
                    if (mojNames.containsKey(obfField)) {
                        tMoj.put(srgField, mojNames.get(obfField));
                    }
                }
            }

            for (Map.Entry<String, Map<String, String>> ce : obfMethodToInter.entrySet()) {
                String obfClass = ce.getKey();
                String mojClass = obfToMoj.getOrDefault(obfClass, obfClass);
                Map<String, String> srgMap = obfMethodToSrg.getOrDefault(obfClass, Collections.emptyMap());
                Map<String, String> target = mojSrgMethodToInter.computeIfAbsent(mojClass, k -> new HashMap<>());
                for (Map.Entry<String, String> me : ce.getValue().entrySet()) {
                    String obfKey = me.getKey();
                    int paren = obfKey.indexOf('(');
                    String obfName = obfKey.substring(0, paren);
                    String obfDesc = obfKey.substring(paren);
                    String srgName = srgMap.getOrDefault(obfKey, obfName);
                    String mojDesc = obfToMojRemapper.mapMethodDesc(obfDesc);
                    target.put(srgName + mojDesc, me.getValue());
                }
            }

            for (Map.Entry<String, List<String[]>> pe : rawProGuardMethods.entrySet()) {
                String obfClass = pe.getKey();
                String mojClass = obfToMoj.getOrDefault(obfClass, obfClass);
                Map<String, String> srgMap = obfMethodToSrg.getOrDefault(obfClass, Collections.emptyMap());
                Map<String, String> target = mojMethodSigToMojName.computeIfAbsent(mojClass, k -> new HashMap<>());
                for (String[] arr : pe.getValue()) {
                    String mojDesc = toJvmMethodDesc(arr[0], arr[2]);
                    if (mojDesc == null) continue;
                    String obfDesc = mapDescMojToObf(mojDesc);
                    String srgName = srgMap.getOrDefault(arr[3] + obfDesc, arr[3]);
                    target.put(srgName + mojDesc, arr[1]);
                }
            }

            for (ClassNode cn : vanillaNodes.values()) {
                List<String> ps = new ArrayList<>();
                if (cn.superName != null) ps.add(cn.superName);
                if (cn.interfaces != null) ps.addAll(cn.interfaces);
                vanillaParents.put(cn.name, ps);
            }
        }

        private String toJvmTypeDesc(String javaType) {
            String t = javaType.trim();
            if (t.isEmpty()) return null;
            int dims = 0;
            while (t.endsWith("[]")) {
                dims++;
                t = t.substring(0, t.length() - 2).trim();
            }
            String base = switch (t) {
                case "void" -> "V";
                case "boolean" -> "Z";
                case "byte" -> "B";
                case "char" -> "C";
                case "short" -> "S";
                case "int" -> "I";
                case "long" -> "J";
                case "float" -> "F";
                case "double" -> "D";
                default -> "L" + t.replace('.', '/') + ";";
            };
            return "[".repeat(dims) + base;
        }

        private String toJvmMethodDesc(String retType, String argsStr) {
            String ret = toJvmTypeDesc(retType);
            if (ret == null) return null;
            StringBuilder sb = new StringBuilder("(");
            if (!argsStr.isEmpty()) {
                for (String part : argsStr.split(",")) {
                    String d = toJvmTypeDesc(part);
                    if (d == null) return null;
                    sb.append(d);
                }
            }
            sb.append(")").append(ret);
            return sb.toString();
        }

        private String mapDescMojToObf(String mojDesc) {
            Remapper r = new Remapper() {
                @Override public String map(String internalName) { return mojToObf.getOrDefault(internalName, internalName); }
            };
            return r.mapMethodDesc(mojDesc);
        }

        String mapClass(String moj) {
            if (moj == null) return null;
            String direct = mojToInter.get(moj);
            if (direct != null) return direct;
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

        String resolveMethodInter(String mojOwner, String srgName, String mojDesc) {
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
                List<String> ps = vanillaParents.get(cur);
                if (ps != null) q.addAll(ps);
            }
            return srgName;
        }

        String resolveMethodMojName(String mojOwner, String srgName, String mojDesc) {
            if ("<init>".equals(srgName) || "<clinit>".equals(srgName)) return srgName;
            String key = srgName + mojDesc;
            Deque<String> q = new ArrayDeque<>();
            Set<String> seen = new HashSet<>();
            q.add(mojOwner);
            while (!q.isEmpty()) {
                String cur = q.poll();
                if (!seen.add(cur)) continue;
                Map<String, String> m = mojMethodSigToMojName.get(cur);
                if (m != null && m.containsKey(key)) return m.get(key);
                List<String> ps = vanillaParents.get(cur);
                if (ps != null) q.addAll(ps);
            }
            return srgName;
        }

        String resolveFieldInter(String mojOwner, String srgName) {
            Deque<String> q = new ArrayDeque<>();
            Set<String> seen = new HashSet<>();
            q.add(mojOwner);
            while (!q.isEmpty()) {
                String cur = q.poll();
                if (!seen.add(cur)) continue;
                Map<String, String> m = mojSrgFieldToInter.get(cur);
                if (m != null && m.containsKey(srgName)) return m.get(srgName);
                List<String> ps = vanillaParents.get(cur);
                if (ps != null) q.addAll(ps);
            }
            return srgName;
        }

        Remapper srgToInterRemapper() {
            return new Remapper() {
                @Override public String map(String internalName) { return mapClass(internalName); }
                @Override public String mapMethodName(String owner, String name, String desc) { return resolveMethodInter(owner, name, desc); }
                @Override public String mapFieldName(String owner, String name, String desc) { return resolveFieldInter(owner, name); }
            };
        }
    }

    // ==================== RECORDS & MODELS ====================

    record MethodId(String cls, String name, String desc) implements Comparable<MethodId> {
        String key() { return cls + "#" + name + desc; }
        @Override public int compareTo(MethodId o) {
            int c = cls.compareTo(o.cls);
            if (c != 0) return c;
            c = name.compareTo(o.name);
            return c != 0 ? c : desc.compareTo(o.desc);
        }
    }

    record FieldId(String cls, String name, String desc) implements Comparable<FieldId> {
        String key() { return cls + "." + name + ":" + desc; }
        @Override public int compareTo(FieldId o) {
            int c = cls.compareTo(o.cls);
            if (c != 0) return c;
            c = name.compareTo(o.name);
            return c != 0 ? c : desc.compareTo(o.desc);
        }
    }

    record LineCluster(MethodId method, int startLine, int endLine, Set<Integer> exactLines, boolean headerMatchAllowed) {
        int span() { return endLine - startLine; }
    }

    static final class ChangeUnit {
        final String id;
        final String kind;
        final String patchFile;
        final int hunkIndex;
        final int editIndex;
        final int oldStart, oldCount, newStart, newCount;
        final int addedLines, deletedLines;
        final MethodId targetMethod;

        ChangeUnit(String id, String kind, String patchFile, int hunkIndex, int editIndex,
                   int oldStart, int oldCount, int newStart, int newCount,
                   int addedLines, int deletedLines, MethodId targetMethod) {
            this.id = id;
            this.kind = kind;
            this.patchFile = patchFile;
            this.hunkIndex = hunkIndex;
            this.editIndex = editIndex;
            this.oldStart = oldStart;
            this.oldCount = oldCount;
            this.newStart = newStart;
            this.newCount = newCount;
            this.addedLines = addedLines;
            this.deletedLines = deletedLines;
            this.targetMethod = targetMethod;
        }
    }

    static final class NonQuestionEdit {
        final String id;
        final String patchFile;
        final int hunkIndex;
        final int editIndex;
        final int oldStart, oldCount, newStart, newCount;
        final String category;
        final String detail;

        NonQuestionEdit(String id, String patchFile, int hunkIndex, int editIndex,
                        int oldStart, int oldCount, int newStart, int newCount,
                        String category, String detail) {
            this.id = id;
            this.patchFile = patchFile;
            this.hunkIndex = hunkIndex;
            this.editIndex = editIndex;
            this.oldStart = oldStart;
            this.oldCount = oldCount;
            this.newStart = newStart;
            this.newCount = newCount;
            this.category = category;
            this.detail = detail;
        }
    }

    static final class BaseMethodData {
        final MethodId id;
        final String interOwner;
        final String interName;
        final String interDesc;
        final String mojMethodName;
        final boolean clientOnly;
        final TreeSet<MethodId> collapsedMembers = new TreeSet<>();
        final List<ChangeUnit> changes = new ArrayList<>();
        String supersededForgeSig = null;

        final TreeSet<String> addedFieldsRead = new TreeSet<>();
        final TreeSet<String> addedFieldsWritten = new TreeSet<>();
        final TreeSet<String> addedMethodsCalled = new TreeSet<>();
        final TreeSet<String> addedClassesReferenced = new TreeSet<>();
        final TreeSet<String> addedInterfacesOnClass = new TreeSet<>();
        final TreeSet<String> superChanges = new TreeSet<>();
        final TreeSet<String> changedFieldsAccessed = new TreeSet<>();
        final TreeSet<String> accessTransformersUsed = new TreeSet<>();
        final TreeSet<String> d17Transforms = new TreeSet<>();
        final TreeSet<String> calledForgeMethods = new TreeSet<>();

        boolean activeConflict = false;
        boolean renderOnlyConflict = false;
        boolean hasRenderConflict = false;
        final TreeSet<String> conflictMods = new TreeSet<>();
        final TreeSet<String> conflictMethodKeys = new TreeSet<>();

        BaseMethodData(MethodId id, String interOwner, String interName, String interDesc, String mojMethodName, boolean clientOnly) {
            this.id = id;
            this.interOwner = interOwner;
            this.interName = interName;
            this.interDesc = interDesc;
            this.mojMethodName = mojMethodName;
            this.clientOnly = clientOnly;
        }

        String interKey() { return interOwner + "#" + interName + interDesc; }
    }

    // ==================== CLASS / BYTECODE HELPERS ====================

    static Map<String, byte[]> loadJarBytes(Path... jars) throws IOException {
        Map<String, byte[]> out = new HashMap<>();
        for (Path jar : jars) {
            if (!Files.exists(jar)) throw new FileNotFoundException("Missing required jar: " + jar);
            try (ZipFile zf = new ZipFile(jar.toFile())) {
                Enumeration<? extends ZipEntry> en = zf.entries();
                while (en.hasMoreElements()) {
                    ZipEntry ze = en.nextElement();
                    if (!ze.getName().endsWith(".class")) continue;
                    String internal = ze.getName().substring(0, ze.getName().length() - 6);
                    if (!out.containsKey(internal)) {
                        try (InputStream is = zf.getInputStream(ze)) {
                            out.put(internal, is.readAllBytes());
                        }
                    }
                }
            }
        }
        return out;
    }

    static Map<String, ClassNode> parseAllClasses(Map<String, byte[]> raw) {
        Map<String, ClassNode> out = new HashMap<>(raw.size());
        for (Map.Entry<String, byte[]> e : raw.entrySet()) {
            ClassNode cn = new ClassNode();
            new ClassReader(e.getValue()).accept(cn, 0);
            out.put(e.getKey(), cn);
        }
        return out;
    }

    static MethodNode findMethod(ClassNode cn, String name, String desc) {
        if (cn == null || cn.methods == null) return null;
        for (MethodNode mn : cn.methods) {
            if (mn.name.equals(name) && mn.desc.equals(desc)) return mn;
        }
        return null;
    }

    static boolean isPureAnonymousSegment(String internalName) {
        int d = internalName.lastIndexOf('$');
        if (d < 0 || d == internalName.length() - 1) return false;
        for (int i = d + 1; i < internalName.length(); i++) {
            if (!Character.isDigit(internalName.charAt(i))) return false;
        }
        return true;
    }

    static boolean isAnonOrLocalOrSyntheticClass(String clsName, Map<String, ClassNode> forgeNodes, Map<String, ClassNode> vanillaNodes) {
        int firstDollar = clsName.indexOf('$');
        if (firstDollar < 0) return false;
        ClassNode cn = forgeNodes.getOrDefault(clsName, vanillaNodes.get(clsName));
        if (cn != null) {
            if ((cn.access & Opcodes.ACC_SYNTHETIC) != 0) return true;
            if (cn.outerMethod != null) return true;
        }
        String[] parts = clsName.substring(firstDollar + 1).split("\\$");
        for (String seg : parts) {
            if (!seg.isEmpty() && Character.isDigit(seg.charAt(0))) return true;
        }
        return false;
    }

    static boolean isSyntheticOrLambdaMethod(MethodNode mn) {
        if (mn == null) return false;
        if ("<init>".equals(mn.name) || "<clinit>".equals(mn.name)) return false;
        return (mn.access & (Opcodes.ACC_SYNTHETIC | Opcodes.ACC_BRIDGE)) != 0
                || mn.name.startsWith("lambda$")
                || mn.name.startsWith("access$");
    }

    static boolean isEnumBoilerplateUnchanged(ClassNode vcn, ClassNode fcn, MethodNode fmn) {
        if (vcn == null || fcn == null || (fcn.access & Opcodes.ACC_ENUM) == 0) return false;
        String sig = fmn.name + fmn.desc;
        boolean isValues = sig.equals("values()[L" + fcn.name + ";");
        boolean isValueOf = sig.equals("valueOf(Ljava/lang/String;)L" + fcn.name + ";");
        boolean isSynthValues = (fmn.access & Opcodes.ACC_SYNTHETIC) != 0 && fmn.desc.equals("()[L" + fcn.name + ";");
        if (!isValues && !isValueOf && !isSynthValues) return false;
        MethodNode vmn = findMethod(vcn, fmn.name, fmn.desc);
        return vmn != null && methodInsnsEqual(vmn, fmn);
    }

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

    // ==================== OUTER METHOD COLLAPSE (LAMBDA + ANONYMOUS INNER CLASS) ====================

    static final class OuterResolver {
        final Map<String, ClassNode> forgeNodes;
        final Map<String, ClassNode> vanillaNodes;
        final Map<MethodId, List<MethodId>> forgeMethodCallers = new HashMap<>();
        final Map<MethodId, List<MethodId>> vanillaMethodCallers = new HashMap<>();
        final Map<String, List<MethodId>> forgeClassInstantiators = new HashMap<>();
        final Map<String, List<MethodId>> vanillaClassInstantiators = new HashMap<>();
        final Map<MethodId, MethodId> cache = new HashMap<>();

        OuterResolver(Map<String, ClassNode> forgeNodes, Map<String, ClassNode> vanillaNodes) {
            this.forgeNodes = forgeNodes;
            this.vanillaNodes = vanillaNodes;
            indexCallGraph(forgeNodes, forgeMethodCallers, forgeClassInstantiators);
            indexCallGraph(vanillaNodes, vanillaMethodCallers, vanillaClassInstantiators);
        }

        private void indexCallGraph(
                Map<String, ClassNode> nodes,
                Map<MethodId, List<MethodId>> callersOut,
                Map<String, List<MethodId>> instOut
        ) {
            List<String> sortedNames = new ArrayList<>(nodes.keySet());
            Collections.sort(sortedNames);
            for (String cls : sortedNames) {
                ClassNode cn = nodes.get(cls);
                List<MethodNode> mns = new ArrayList<>(cn.methods);
                mns.sort(Comparator.comparing((MethodNode m) -> m.name).thenComparing(m -> m.desc));
                for (MethodNode mn : mns) {
                    if (mn.instructions == null) continue;
                    MethodId caller = new MethodId(cls, mn.name, mn.desc);
                    for (AbstractInsnNode insn = mn.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                        if (insn instanceof InvokeDynamicInsnNode indy && indy.bsmArgs != null) {
                            for (Object arg : indy.bsmArgs) {
                                if (arg instanceof Handle h) {
                                    MethodId target = new MethodId(h.getOwner(), h.getName(), h.getDesc());
                                    addUnique(callersOut, target, caller);
                                }
                            }
                        } else if (insn instanceof MethodInsnNode mi) {
                            MethodId target = new MethodId(mi.owner, mi.name, mi.desc);
                            addUnique(callersOut, target, caller);
                            if (mi.getOpcode() == Opcodes.INVOKESPECIAL && "<init>".equals(mi.name) && !mi.owner.equals(cls)) {
                                addUnique(instOut, mi.owner, caller);
                            }
                        } else if (insn instanceof TypeInsnNode ti && ti.getOpcode() == Opcodes.NEW && !ti.desc.equals(cls)) {
                            addUnique(instOut, ti.desc, caller);
                        } else if (insn instanceof FieldInsnNode fi && fi.getOpcode() == Opcodes.GETSTATIC
                                && !fi.owner.equals(cls) && fi.name.startsWith("$SwitchMap$")) {
                            addUnique(instOut, fi.owner, caller);
                        }
                    }
                }
            }
        }

        private static <K, V> void addUnique(Map<K, List<V>> map, K key, V val) {
            List<V> list = map.computeIfAbsent(key, k -> new ArrayList<>());
            if (!list.contains(val)) list.add(val);
        }

        private boolean isDelegatingConstructor(ClassNode ownerCn, MethodNode mn) {
            if (!"<init>".equals(mn.name) || mn.instructions == null || ownerCn == null) return false;
            for (AbstractInsnNode insn = mn.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                if (insn instanceof MethodInsnNode mi && mi.getOpcode() == Opcodes.INVOKESPECIAL && "<init>".equals(mi.name)) {
                    if (mi.owner.equals(ownerCn.name)) return true;
                    if (mi.owner.equals(ownerCn.superName)) return false;
                }
            }
            return false;
        }

        private MethodId pickBestCaller(List<MethodId> candidates, boolean preferForge) {
            if (candidates == null || candidates.isEmpty()) return null;
            List<MethodId> sorted = new ArrayList<>(candidates);
            Map<String, ClassNode> primary = preferForge ? forgeNodes : vanillaNodes;
            Map<String, ClassNode> secondary = preferForge ? vanillaNodes : forgeNodes;
            sorted.sort((a, b) -> {
                ClassNode ca = primary.getOrDefault(a.cls(), secondary.get(a.cls()));
                ClassNode cb = primary.getOrDefault(b.cls(), secondary.get(b.cls()));
                MethodNode ma = findMethod(ca, a.name(), a.desc());
                MethodNode mb = findMethod(cb, b.name(), b.desc());
                boolean da = ma != null && isDelegatingConstructor(ca, ma);
                boolean db = mb != null && isDelegatingConstructor(cb, mb);
                if (da != db) return da ? 1 : -1;
                boolean sa = isSyntheticOrLambdaMethod(ma);
                boolean sb = isSyntheticOrLambdaMethod(mb);
                if (sa != sb) return sa ? 1 : -1;
                return a.compareTo(b);
            });
            return sorted.get(0);
        }

        MethodId resolve(MethodId start) {
            MethodId cached = cache.get(start);
            if (cached != null) return cached;

            Set<MethodId> visited = new HashSet<>();
            MethodId cur = start;
            while (visited.add(cur)) {
                ClassNode fcn = forgeNodes.get(cur.cls());
                ClassNode vcn = vanillaNodes.get(cur.cls());
                MethodNode fmn = findMethod(fcn, cur.name(), cur.desc());
                MethodNode vmn = findMethod(vcn, cur.name(), cur.desc());
                MethodNode mn = fmn != null ? fmn : vmn;
                boolean inForge = (fmn != null);

                if (mn != null && (mn.access & Opcodes.ACC_BRIDGE) != 0 && mn.instructions != null) {
                    MethodId bridgeTarget = null;
                    for (AbstractInsnNode insn = mn.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                        if (insn instanceof MethodInsnNode mi && mi.owner.equals(cur.cls())
                                && !(mi.name.equals(cur.name()) && mi.desc.equals(cur.desc()))) {
                            bridgeTarget = new MethodId(mi.owner, mi.name, mi.desc);
                            break;
                        }
                    }
                    if (bridgeTarget != null) {
                        cur = bridgeTarget;
                        continue;
                    }
                }

                if (mn != null && isSyntheticOrLambdaMethod(mn)) {
                    List<MethodId> callers = inForge ? forgeMethodCallers.get(cur) : vanillaMethodCallers.get(cur);
                    if (callers == null || callers.isEmpty()) {
                        callers = inForge ? vanillaMethodCallers.get(cur) : forgeMethodCallers.get(cur);
                    }
                    String top = cur.cls().contains("$") ? cur.cls().substring(0, cur.cls().indexOf('$')) : cur.cls();
                    List<MethodId> sameFamily = new ArrayList<>();
                    if (callers != null) {
                        for (MethodId c : callers) {
                            if (c.cls().equals(top) || c.cls().startsWith(top + "$")) sameFamily.add(c);
                        }
                    }
                    MethodId next = pickBestCaller(!sameFamily.isEmpty() ? sameFamily : callers, inForge);
                    if (next != null && !next.equals(cur)) {
                        cur = next;
                        continue;
                    }
                }

                if (isAnonOrLocalOrSyntheticClass(cur.cls(), forgeNodes, vanillaNodes)) {
                    ClassNode cn = fcn != null ? fcn : vcn;
                    if (cn != null && cn.outerClass != null && cn.outerMethod != null && cn.outerMethodDesc != null) {
                        MethodId next = new MethodId(cn.outerClass, cn.outerMethod, cn.outerMethodDesc);
                        if (!next.equals(cur)) {
                            cur = next;
                            continue;
                        }
                    }
                    List<MethodId> inst = (fcn != null) ? forgeClassInstantiators.get(cur.cls()) : vanillaClassInstantiators.get(cur.cls());
                    if (inst == null || inst.isEmpty()) {
                        inst = (fcn != null) ? vanillaClassInstantiators.get(cur.cls()) : forgeClassInstantiators.get(cur.cls());
                    }
                    String parentPrefix = (cn != null && cn.outerClass != null)
                            ? cn.outerClass
                            : cur.cls().substring(0, cur.cls().lastIndexOf('$'));
                    List<MethodId> inParent = new ArrayList<>();
                    if (inst != null) {
                        for (MethodId c : inst) {
                            if (c.cls().equals(parentPrefix)) inParent.add(c);
                        }
                    }
                    MethodId next = pickBestCaller(!inParent.isEmpty() ? inParent : inst, fcn != null);
                    if (next != null && !next.equals(cur)) {
                        cur = next;
                        continue;
                    }
                    ClassNode pCn = (fcn != null ? forgeNodes : vanillaNodes).get(parentPrefix);
                    if (pCn != null && findMethod(pCn, "<clinit>", "()V") != null) {
                        cur = new MethodId(parentPrefix, "<clinit>", "()V");
                        continue;
                    }
                }

                break;
            }

            cache.put(start, cur);
            return cur;
        }
    }

    // ==================== VANILLA HIERARCHY & SYMBOL CLASSIFICATION ====================

    static boolean isInheritedVanillaMethod(String cls, String name, String desc, Map<String, ClassNode> vanillaNodes) {
        if ("<init>".equals(name) || "<clinit>".equals(name)) return false;
        if (OBJECT_METHODS.contains(name + desc)) return true;
        ClassNode start = vanillaNodes.get(cls);
        if (start == null) return false;
        Deque<String> q = new ArrayDeque<>();
        Set<String> seen = new HashSet<>();
        if (start.superName != null) q.add(start.superName);
        if (start.interfaces != null) q.addAll(start.interfaces);
        while (!q.isEmpty()) {
            String cur = q.poll();
            if (!seen.add(cur)) continue;
            ClassNode cn = vanillaNodes.get(cur);
            if (cn == null) continue;
            MethodNode mn = findMethod(cn, name, desc);
            if (mn != null && (mn.access & Opcodes.ACC_PRIVATE) == 0 && (mn.access & Opcodes.ACC_STATIC) == 0) {
                return true;
            }
            if (cn.superName != null) q.add(cn.superName);
            if (cn.interfaces != null) q.addAll(cn.interfaces);
        }
        return false;
    }

    static boolean hasClientOnlyAnnotation(List<AnnotationNode> vis, List<AnnotationNode> invis) {
        for (List<AnnotationNode> list : Arrays.asList(vis, invis)) {
            if (list == null) continue;
            for (AnnotationNode an : list) {
                if ("Lnet/minecraftforge/api/distmarker/OnlyIn;".equals(an.desc) && an.values != null) {
                    for (int i = 0; i + 1 < an.values.size(); i += 2) {
                        if ("value".equals(an.values.get(i)) && an.values.get(i + 1) instanceof String[] arr && arr.length == 2) {
                            if ("CLIENT".equals(arr[1])) return true;
                        }
                    }
                }
            }
        }
        return false;
    }

    static boolean isClientOnlyMethod(
            MethodId mid,
            Map<String, ClassNode> vanillaServerNodes,
            Map<String, ClassNode> forgeNodes
    ) {
        ClassNode srvCn = vanillaServerNodes.get(mid.cls());
        if (srvCn == null) return true;
        ClassNode fCn = forgeNodes.get(mid.cls());
        if (fCn != null && hasClientOnlyAnnotation(fCn.visibleAnnotations, fCn.invisibleAnnotations)) return true;
        MethodNode fMn = findMethod(fCn, mid.name(), mid.desc());
        if (fMn != null && hasClientOnlyAnnotation(fMn.visibleAnnotations, fMn.invisibleAnnotations)) return true;
        if (findMethod(srvCn, mid.name(), mid.desc()) == null) {
            if (!isInheritedVanillaMethod(mid.cls(), mid.name(), mid.desc(), vanillaServerNodes)) {
                return true;
            }
        }
        return false;
    }

    // ==================== SOURCE PATCH PARSER & LINE ATTRIBUTION ====================

    static boolean isSourceOnlyEdit(List<String> deleted, List<String> added, boolean hasRenumberedAnon) {
        List<String> nonBlank = new ArrayList<>();
        for (String s : deleted) { String t = s.trim(); if (!t.isEmpty()) nonBlank.add(t); }
        for (String s : added) { String t = s.trim(); if (!t.isEmpty()) nonBlank.add(t); }
        if (nonBlank.isEmpty()) return true;
        boolean allMeta = true;
        for (String t : nonBlank) {
            if (t.startsWith("import ") || t.startsWith("package ")
                    || t.startsWith("//") || t.startsWith("/*") || t.startsWith("*") || t.endsWith("*/")
                    || t.equals("{") || t.equals("}")) {
                continue;
            }
            if (t.startsWith("@") && !t.contains(";") && !t.contains("{")) {
                int paren = t.indexOf('(');
                if (paren < 0 || t.endsWith(")")) continue;
            }
            allMeta = false;
            break;
        }
        if (allMeta) return true;
        if (deleted.size() == added.size() && !deleted.isEmpty()) {
            boolean paramOnly = true;
            for (int i = 0; i < deleted.size(); i++) {
                String d = PARAM_RENAME_RE.matcher(deleted.get(i)).replaceAll("PARAM").trim();
                String a = PARAM_RENAME_RE.matcher(added.get(i)).replaceAll("PARAM").trim();
                if (!d.equals(a)) { paramOnly = false; break; }
            }
            if (paramOnly) return true;
        }
        return false;
    }

    static boolean isPureTypeHeaderLine(String rawLine) {
        String t = rawLine.trim();
        if (t.isEmpty() || t.startsWith("//") || t.startsWith("/*") || t.startsWith("*")) return false;
        if (RECORD_DECL_HEADER.matcher(t).find()) return false;
        return TYPE_DECL_HEADER.matcher(t).matches();
    }

    static List<LineCluster> buildTightMethodClusters(
            List<String> family,
            Map<String, ClassNode> vanillaNodes,
            Map<String, ClassNode> forgeNodes,
            OuterResolver outerResolver
    ) {
        Map<MethodId, TreeSet<Integer>> linesByMethod = new LinkedHashMap<>();
        for (String cls : family) {
            ClassNode fcn = forgeNodes.get(cls);
            if (fcn == null) continue;
            ClassNode vcn = vanillaNodes.get(cls);
            if (isPureAnonymousSegment(cls) && vcn != null && !Objects.equals(vcn.superName, fcn.superName)) {
                continue;
            }
            for (MethodNode fmn : fcn.methods) {
                if (isEnumBoilerplateUnchanged(vcn, fcn, fmn)) continue;
                if ((fmn.access & Opcodes.ACC_BRIDGE) != 0) continue;
                TreeSet<Integer> ls = new TreeSet<>();
                if (fmn.instructions != null) {
                    for (AbstractInsnNode insn = fmn.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                        if (insn instanceof LineNumberNode lnn) ls.add(lnn.line);
                    }
                }
                if (!ls.isEmpty()) {
                    linesByMethod.put(new MethodId(cls, fmn.name, fmn.desc), ls);
                }
            }
        }

        List<LineCluster> clusters = new ArrayList<>();
        for (Map.Entry<MethodId, TreeSet<Integer>> e : linesByMethod.entrySet()) {
            MethodId mid = e.getKey();
            TreeSet<Integer> ls = e.getValue();
            if ("<init>".equals(mid.name()) || "<clinit>".equals(mid.name())) {
                MethodId outerSelf = outerResolver.resolve(mid);
                TreeSet<Integer> foreignLines = new TreeSet<>();
                for (Map.Entry<MethodId, TreeSet<Integer>> other : linesByMethod.entrySet()) {
                    MethodId om = other.getKey();
                    if (om.equals(mid)) continue;
                    if (!om.cls().equals(mid.cls()) && !om.cls().startsWith(mid.cls() + "$")) continue;
                    if (outerResolver.resolve(om).equals(outerSelf) && !om.cls().equals(mid.cls())) continue;
                    if (outerResolver.resolve(om).equals(mid)) continue;
                    foreignLines.addAll(other.getValue());
                }
                int clusterStart = -1, prev = -1;
                Set<Integer> curExact = new HashSet<>();
                for (int ln : ls) {
                    if (clusterStart < 0) {
                        clusterStart = ln;
                        prev = ln;
                        curExact.add(ln);
                    } else {
                        NavigableSet<Integer> between = foreignLines.subSet(prev, false, ln, false);
                        if (!between.isEmpty() || (ln - prev > 25)) {
                            clusters.add(new LineCluster(mid, clusterStart, prev, new HashSet<>(curExact), "<init>".equals(mid.name())));
                            clusterStart = ln;
                            curExact.clear();
                        }
                        prev = ln;
                        curExact.add(ln);
                    }
                }
                if (clusterStart >= 0) {
                    clusters.add(new LineCluster(mid, clusterStart, prev, curExact, "<init>".equals(mid.name())));
                }
            } else {
                clusters.add(new LineCluster(mid, ls.first(), ls.last(), ls, true));
            }
        }
        return clusters;
    }

    // ==================== D17 LAUNCH TRANSFORMS DISCOVERY ====================

    static final class D17Info {
        final Map<MethodId, TreeSet<String>> coremodsByMethod = new HashMap<>();
        final Map<String, TreeSet<String>> coremodsByClass = new HashMap<>();
        final List<JsonObject> coremodRecords = new ArrayList<>();
        final TreeSet<String> enumExtenderClasses = new TreeSet<>();
        final Map<String, Integer> objectHolderVanillaClasses = new TreeMap<>();
        final Map<String, Integer> objectHolderForgeClasses = new TreeMap<>();
        final TreeSet<String> capabilityTokenClasses = new TreeSet<>();
    }

    @SuppressWarnings("unchecked")
    static D17Info discoverD17(
            MappingTable mappings,
            Map<String, byte[]> vanillaBytes,
            Map<String, byte[]> forgeBytes
    ) throws Exception {
        D17Info info = new D17Info();

        try (ZipFile uzf = new ZipFile(FORGE_UNIVERSAL_JAR.toFile())) {
            ZipEntry cmIdx = uzf.getEntry("META-INF/coremods.json");
            JsonObject idxObj = JsonParser.parseString(new String(uzf.getInputStream(cmIdx).readAllBytes(), StandardCharsets.UTF_8)).getAsJsonObject();

            Constructor<CoreMod> ctor = CoreMod.class.getDeclaredConstructor(ICoreModFile.class, ScriptEngine.class);
            ctor.setAccessible(true);
            Method initMethod = CoreMod.class.getDeclaredMethod("initialize");
            initMethod.setAccessible(true);
            Field jsField = CoreMod.class.getDeclaredField("javaScript");
            jsField.setAccessible(true);

            NashornScriptEngineFactory factory = new NashornScriptEngineFactory();
            ClassLoader cl = QuestionSplitter.class.getClassLoader();

            record CmTx(String cmId, String targetType, Set<String> mojClasses, String mName, String mDesc, String fName, CoreMod cm, JSObject fn) {}
            Map<String, List<CmTx>> txByMoj = new LinkedHashMap<>();
            Map<String, Map<String, TreeSet<String>>> cmTargetMethods = new LinkedHashMap<>();
            Map<String, String> cmScripts = new LinkedHashMap<>();

            for (Map.Entry<String, JsonElement> entry : idxObj.entrySet()) {
                String cmId = entry.getKey();
                String scriptPath = entry.getValue().getAsString();
                cmScripts.put(cmId, scriptPath);
                cmTargetMethods.put(cmId, new TreeMap<>());

                ScriptEngine engine = factory.getScriptEngine(new String[]{"--language=es6"}, cl);
                ICoreModFile cmFile = new ICoreModFile() {
                    @Override public Reader readCoreMod() throws IOException { return readZipText(uzf, scriptPath); }
                    @Override public Path getPath() { return Path.of(scriptPath); }
                    @Override public Reader getAdditionalFile(String fn) throws IOException { return readZipText(uzf, fn); }
                    @Override public String getOwnerId() { return "forge"; }
                };
                CoreMod coreMod = ctor.newInstance(cmFile, engine);
                initMethod.invoke(coreMod);
                if (coreMod.hasError()) throw new IllegalStateException("CoreMod init failed: " + cmId, coreMod.getError());

                Map<String, ? extends Bindings> jsMap = (Map<String, ? extends Bindings>) jsField.get(coreMod);
                if (jsMap != null) {
                    for (Bindings tb : jsMap.values()) {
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
                            cmTargetMethods.get(cmId).computeIfAbsent(c, k -> new TreeSet<>());
                        }
                    }
                }
            }

            for (Map.Entry<String, List<CmTx>> e : txByMoj.entrySet()) {
                String moj = e.getKey();
                byte[] base = forgeBytes.containsKey(moj) ? forgeBytes.get(moj) : vanillaBytes.get(moj);
                if (base == null) continue;
                ClassNode work = new ClassNode();
                new ClassReader(base).accept(work, 0);
                for (CmTx tx : e.getValue()) {
                    ClassNode snap = new ClassNode();
                    work.accept(snap);
                    CoreModTracker.setCoreMod(tx.cm());
                    try {
                        if ("CLASS".equals(tx.targetType())) tx.fn().call(null, work);
                        else if ("METHOD".equals(tx.targetType())) {
                            for (MethodNode m : work.methods) if (m.name.equals(tx.mName()) && m.desc.equals(tx.mDesc())) tx.fn().call(null, m);
                        } else if ("FIELD".equals(tx.targetType())) {
                            for (FieldNode f : work.fields) if (f.name.equals(tx.fName())) tx.fn().call(null, f);
                        }
                    } finally {
                        CoreModTracker.clearCoreMod();
                    }
                    Map<String, MethodNode> bMap = new HashMap<>();
                    for (MethodNode m : snap.methods) bMap.put(m.name + m.desc, m);
                    for (MethodNode m : work.methods) {
                        String sig = m.name + m.desc;
                        MethodNode bm = bMap.get(sig);
                        if (bm == null || !methodInsnsEqual(bm, m)) {
                            MethodId mid = new MethodId(moj, m.name, m.desc);
                            info.coremodsByMethod.computeIfAbsent(mid, k -> new TreeSet<>()).add(tx.cmId());
                            info.coremodsByClass.computeIfAbsent(moj, k -> new TreeSet<>()).add(tx.cmId());
                            cmTargetMethods.get(tx.cmId()).computeIfAbsent(moj, k -> new TreeSet<>()).add(sig);
                        }
                    }
                }
            }

            List<String> sortedCmIds = new ArrayList<>(cmScripts.keySet());
            Collections.sort(sortedCmIds);
            for (String cmId : sortedCmIds) {
                JsonObject cmo = new JsonObject();
                cmo.addProperty("id", cmId);
                cmo.addProperty("script", cmScripts.get(cmId));
                JsonArray tArr = new JsonArray();
                for (Map.Entry<String, TreeSet<String>> te : cmTargetMethods.get(cmId).entrySet()) {
                    JsonObject to = new JsonObject();
                    to.addProperty("moj_class", te.getKey());
                    to.addProperty("inter_class", mappings.mapClass(te.getKey()));
                    to.addProperty("present_in_mc", forgeBytes.containsKey(te.getKey()) || vanillaBytes.containsKey(te.getKey()));
                    JsonArray ma = new JsonArray();
                    te.getValue().forEach(ma::add);
                    to.add("modified_methods", ma);
                    tArr.add(to);
                }
                cmo.add("targets", tArr);
                info.coremodRecords.add(cmo);
            }
        }

        RuntimeEnumExtender enumExt = new RuntimeEnumExtender();
        Set<String> allMc = new TreeSet<>(vanillaBytes.keySet());
        allMc.addAll(forgeBytes.keySet());
        for (String moj : allMc) {
            Type t = Type.getObjectType(moj);
            if (enumExt.handlesClass(t, false).isEmpty()) continue;
            byte[] b = forgeBytes.getOrDefault(moj, vanillaBytes.get(moj));
            ClassNode cn = new ClassNode();
            new ClassReader(b).accept(cn, 0);
            if ((cn.access & Opcodes.ACC_ENUM) != 0
                    && enumExt.processClassWithFlags(ILaunchPluginService.Phase.AFTER, cn, t, "classloading") != 0) {
                info.enumExtenderClasses.add(moj);
            }
        }

        ObjectHolderDefinalize ohd = new ObjectHolderDefinalize();
        int psf = Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC | Opcodes.ACC_FINAL;
        for (String moj : new TreeSet<>(vanillaBytes.keySet())) {
            Type t = Type.getObjectType(moj);
            if (ohd.handlesClass(t, false).isEmpty()) continue;
            byte[] b = forgeBytes.getOrDefault(moj, vanillaBytes.get(moj));
            ClassNode cn = new ClassNode();
            new ClassReader(b).accept(cn, 0);
            int before = 0;
            for (FieldNode fn : cn.fields) if ((fn.access & psf) == psf && fn.desc.startsWith("L")) before++;
            if (ohd.processClassWithFlags(ILaunchPluginService.Phase.AFTER, cn, t, "classloading") != 0) {
                int after = 0;
                for (FieldNode fn : cn.fields) if ((fn.access & psf) == psf && fn.desc.startsWith("L")) after++;
                info.objectHolderVanillaClasses.put(moj, before - after);
            }
        }

        CapabilityTokenSubclass capToken = new CapabilityTokenSubclass();
        Map<String, byte[]> univBytes = loadJarBytes(FORGE_UNIVERSAL_JAR);
        for (String cls : new TreeSet<>(univBytes.keySet())) {
            byte[] b = univBytes.get(cls);
            Type t = Type.getObjectType(cls);
            if (!ohd.handlesClass(t, false).isEmpty()) {
                ClassNode cn = new ClassNode();
                new ClassReader(b).accept(cn, 0);
                int before = 0;
                for (FieldNode fn : cn.fields) if ((fn.access & psf) == psf && fn.desc.startsWith("L")) before++;
                if (ohd.processClassWithFlags(ILaunchPluginService.Phase.AFTER, cn, t, "classloading") != 0) {
                    int after = 0;
                    for (FieldNode fn : cn.fields) if ((fn.access & psf) == psf && fn.desc.startsWith("L")) after++;
                    info.objectHolderForgeClasses.put(cls, Math.max(1, before - after));
                }
            }
            if (!capToken.handlesClass(t, false).isEmpty()) {
                ClassNode cn = new ClassNode();
                new ClassReader(b).accept(cn, 0);
                if (capToken.processClassWithFlags(ILaunchPluginService.Phase.AFTER, cn, t, "classloading") != 0) {
                    info.capabilityTokenClasses.add(cls);
                }
            }
        }

        return info;
    }

    static Reader readZipText(ZipFile zf, String path) throws IOException {
        String norm = path.startsWith("/") ? path.substring(1) : path;
        ZipEntry ze = zf.getEntry(norm);
        if (ze == null) throw new FileNotFoundException("Missing entry in jar: " + norm);
        return new StringReader(new String(zf.getInputStream(ze).readAllBytes(), StandardCharsets.UTF_8));
    }

    // ==================== UNION-FIND ====================

    static final class UnionFind {
        final int[] parent;
        UnionFind(int n) {
            parent = new int[n];
            for (int i = 0; i < n; i++) parent[i] = i;
        }
        int find(int x) {
            while (parent[x] != x) {
                parent[x] = parent[parent[x]];
                x = parent[x];
            }
            return x;
        }
        void union(int a, int b) {
            int ra = find(a), rb = find(b);
            if (ra == rb) return;
            if (ra < rb) parent[rb] = ra;
            else parent[ra] = rb;
        }
    }

    // ==================== HIERARCHY RESOLUTION FOR ADDED MEMBERS ====================

    static FieldId resolveAddedFieldTarget(
            String owner, String name, String desc,
            Map<String, ClassNode> forgeNodes,
            Set<FieldId> addedFieldsSet
    ) {
        Deque<String> q = new ArrayDeque<>();
        Set<String> seen = new HashSet<>();
        q.add(owner);
        while (!q.isEmpty()) {
            String cur = q.poll();
            if (!seen.add(cur)) continue;
            FieldId cand = new FieldId(cur, name, desc);
            if (addedFieldsSet.contains(cand)) return cand;
            ClassNode cn = forgeNodes.get(cur);
            if (cn != null) {
                if (cn.fields != null && cn.fields.stream().anyMatch(f -> f.name.equals(name) && f.desc.equals(desc))) {
                    return null;
                }
                if (cn.superName != null) q.add(cn.superName);
                if (cn.interfaces != null) q.addAll(cn.interfaces);
            }
        }
        return null;
    }

    static MethodId resolveAddedMethodTarget(
            String owner, String name, String desc,
            Map<String, ClassNode> forgeNodes,
            Map<String, ClassNode> vanillaNodes,
            Set<MethodId> addedMethodsSet
    ) {
        if ("<init>".equals(name) || "<clinit>".equals(name)) {
            MethodId direct = new MethodId(owner, name, desc);
            return addedMethodsSet.contains(direct) ? direct : null;
        }
        if (vanillaNodes.containsKey(owner)) {
            ClassNode vOwner = vanillaNodes.get(owner);
            if (findMethod(vOwner, name, desc) != null || isInheritedVanillaMethod(owner, name, desc, vanillaNodes)) {
                return null;
            }
        }
        Deque<String> q = new ArrayDeque<>();
        Set<String> seen = new HashSet<>();
        q.add(owner);
        while (!q.isEmpty()) {
            String cur = q.poll();
            if (!seen.add(cur)) continue;
            MethodId cand = new MethodId(cur, name, desc);
            if (addedMethodsSet.contains(cand)) return cand;
            ClassNode cn = forgeNodes.get(cur);
            if (cn != null) {
                if (cn.superName != null) q.add(cn.superName);
                if (cn.interfaces != null) q.addAll(cn.interfaces);
            }
        }
        return null;
    }

    // ==================== MAIN PIPELINE ====================

    public static void main(String[] args) throws Exception {
        long t0 = System.currentTimeMillis();

        Map<String, byte[]> vanillaClientBytes = loadJarBytes(VANILLA_SRG_CLIENT_JAR);
        Map<String, byte[]> vanillaServerBytes = loadJarBytes(VANILLA_SRG_SERVER_JAR);
        Map<String, byte[]> vanillaBytes = new HashMap<>(vanillaClientBytes);
        for (Map.Entry<String, byte[]> e : vanillaServerBytes.entrySet()) {
            vanillaBytes.putIfAbsent(e.getKey(), e.getValue());
        }
        Map<String, byte[]> forgeBytes = loadJarBytes(FORGE_PATCHED_JAR);

        Map<String, ClassNode> vanillaNodes = parseAllClasses(vanillaBytes);
        Map<String, ClassNode> vanillaServerNodes = parseAllClasses(vanillaServerBytes);
        Map<String, ClassNode> forgeNodes = parseAllClasses(forgeBytes);

        MappingTable mappings = new MappingTable();
        mappings.load(vanillaNodes);
        Remapper srgToInter = mappings.srgToInterRemapper();
        OuterResolver outerResolver = new OuterResolver(forgeNodes, vanillaNodes);
        D17Info d17 = discoverD17(mappings, vanillaBytes, forgeBytes);

        Map<String, List<String>> forgeByTop = new HashMap<>();
        for (String cls : forgeNodes.keySet()) {
            int d = cls.indexOf('$');
            String top = d >= 0 ? cls.substring(0, d) : cls;
            forgeByTop.computeIfAbsent(top, k -> new ArrayList<>()).add(cls);
        }
        for (List<String> list : forgeByTop.values()) Collections.sort(list);

        // 1. Inventory all D7 Supp 2 structural & added symbols across Forge-patched classes
        TreeSet<String> addedClasses = new TreeSet<>();
        Map<String, String> superChanges = new TreeMap<>();
        Map<String, TreeSet<String>> addedInterfaces = new TreeMap<>();
        TreeSet<FieldId> addedFields = new TreeSet<>();
        Map<String, Map<String, String[]>> changedFields = new TreeMap<>();
        TreeSet<MethodId> addedMethods = new TreeSet<>();
        Map<MethodId, MethodId> inPlaceSupersededToVanilla = new HashMap<>();
        Map<MethodId, MethodId> vanillaToSupersededForge = new HashMap<>();

        for (String cls : new TreeSet<>(forgeNodes.keySet())) {
            ClassNode fcn = forgeNodes.get(cls);
            ClassNode vcn = vanillaNodes.get(cls);
            if (vcn == null) {
                addedClasses.add(cls);
                if (!isAnonOrLocalOrSyntheticClass(cls, forgeNodes, vanillaNodes)) {
                    for (FieldNode ffn : fcn.fields) {
                        if ((ffn.access & Opcodes.ACC_SYNTHETIC) == 0) {
                            addedFields.add(new FieldId(cls, ffn.name, ffn.desc));
                        }
                    }
                    for (MethodNode fmn : fcn.methods) {
                        if (!isSyntheticOrLambdaMethod(fmn)) {
                            addedMethods.add(new MethodId(cls, fmn.name, fmn.desc));
                        }
                    }
                }
                continue;
            }
            if (isPureAnonymousSegment(cls) && !Objects.equals(vcn.superName, fcn.superName)) {
                continue;
            }
            boolean anonOrLocal = isAnonOrLocalOrSyntheticClass(cls, forgeNodes, vanillaNodes);
            if (!anonOrLocal) {
                if (!Objects.equals(vcn.superName, fcn.superName)) {
                    superChanges.put(cls, fcn.superName);
                }
                Set<String> vIfs = new HashSet<>(vcn.interfaces != null ? vcn.interfaces : List.of());
                if (fcn.interfaces != null) {
                    for (String iface : fcn.interfaces) {
                        if (!vIfs.contains(iface)) {
                            addedInterfaces.computeIfAbsent(cls, k -> new TreeSet<>()).add(iface);
                        }
                    }
                }
            }

            Map<String, FieldNode> vfMap = new HashMap<>();
            for (FieldNode vfn : vcn.fields) vfMap.put(vfn.name, vfn);
            for (FieldNode ffn : fcn.fields) {
                FieldNode vfn = vfMap.get(ffn.name);
                if (vfn == null) {
                    if (!anonOrLocal && (ffn.access & Opcodes.ACC_SYNTHETIC) == 0) {
                        addedFields.add(new FieldId(cls, ffn.name, ffn.desc));
                    }
                } else if (!vfn.desc.equals(ffn.desc) && !anonOrLocal) {
                    changedFields.computeIfAbsent(cls, k -> new TreeMap<>())
                            .put(ffn.name, new String[]{vfn.desc, ffn.desc});
                }
            }

            Set<String> fSigs = new HashSet<>();
            for (MethodNode fmn : fcn.methods) fSigs.add(fmn.name + fmn.desc);
            List<MethodNode> missingVanilla = new ArrayList<>();
            for (MethodNode vmn : vcn.methods) {
                if (isSyntheticOrLambdaMethod(vmn)) continue;
                if (!fSigs.contains(vmn.name + vmn.desc)) {
                    missingVanilla.add(vmn);
                }
            }
            Set<String> vSigs = new HashSet<>();
            for (MethodNode vmn : vcn.methods) vSigs.add(vmn.name + vmn.desc);
            if (!anonOrLocal && !missingVanilla.isEmpty()) {
                for (MethodNode vmn : missingVanilla) {
                    List<MethodNode> addedSameKind = new ArrayList<>();
                    for (MethodNode fmn : fcn.methods) {
                        if (vSigs.contains(fmn.name + fmn.desc) || isSyntheticOrLambdaMethod(fmn)) continue;
                        if ("<init>".equals(vmn.name) && "<init>".equals(fmn.name)) {
                            addedSameKind.add(fmn);
                        } else if (!"<init>".equals(vmn.name) && !"<init>".equals(fmn.name)) {
                            addedSameKind.add(fmn);
                        }
                    }
                    if (addedSameKind.size() == 1) {
                        MethodNode rep = addedSameKind.get(0);
                        MethodId vId = new MethodId(cls, vmn.name, vmn.desc);
                        MethodId fId = new MethodId(cls, rep.name, rep.desc);
                        inPlaceSupersededToVanilla.put(fId, vId);
                        vanillaToSupersededForge.put(vId, fId);
                    }
                }
            }

            if (!anonOrLocal) {
                for (MethodNode fmn : fcn.methods) {
                    if (vSigs.contains(fmn.name + fmn.desc)) continue;
                    if (isSyntheticOrLambdaMethod(fmn)) continue;
                    MethodId fId = new MethodId(cls, fmn.name, fmn.desc);
                    if (inPlaceSupersededToVanilla.containsKey(fId)) continue;
                    if (isInheritedVanillaMethod(cls, fmn.name, fmn.desc, vanillaNodes)) continue;
                    addedMethods.add(fId);
                }
            }
        }

        java.util.function.Predicate<MethodId> isOuterVanillaMethod = (MethodId mid) -> {
            if (!vanillaNodes.containsKey(mid.cls())) return false;
            if (isAnonOrLocalOrSyntheticClass(mid.cls(), forgeNodes, vanillaNodes)) return false;
            ClassNode vcn = vanillaNodes.get(mid.cls());
            ClassNode fcn = forgeNodes.get(mid.cls());
            MethodNode fmn = findMethod(fcn, mid.name(), mid.desc());
            MethodNode vmn = findMethod(vcn, mid.name(), mid.desc());
            if (fmn != null && isSyntheticOrLambdaMethod(fmn)) return false;
            if (vmn != null && isSyntheticOrLambdaMethod(vmn)) return false;
            if (fmn != null && isEnumBoilerplateUnchanged(vcn, fcn, fmn)) return false;
            if (vmn != null) return true;
            if (inPlaceSupersededToVanilla.containsKey(mid)) return true;
            return isInheritedVanillaMethod(mid.cls(), mid.name(), mid.desc(), vanillaNodes);
        };

        java.util.function.UnaryOperator<MethodId> canonicalVanillaMethod = (MethodId mid) ->
                inPlaceSupersededToVanilla.getOrDefault(mid, mid);

        // 2. Parse Access Transformers & all 662 .java.patch files (1,938 hunks)
        List<String> rawAts = new ArrayList<>();
        Map<String, String> atByMemberKey = new HashMap<>();

        int patchFileCount = 0;
        int totalHunks = 0;
        Map<MethodId, BaseMethodData> baseMethods = new TreeMap<>();
        Map<MethodId, TreeSet<MethodId>> collapsedByOuter = new HashMap<>();
        List<NonQuestionEdit> nonQuestionEdits = new ArrayList<>();

        java.util.function.Function<MethodId, BaseMethodData> ensureBaseMethod = (MethodId rawMid) -> {
            MethodId mid = canonicalVanillaMethod.apply(rawMid);
            return baseMethods.computeIfAbsent(mid, m -> {
                String interCls = mappings.mapClass(m.cls());
                String interName = srgToInter.mapMethodName(m.cls(), m.name(), m.desc());
                String interDesc = srgToInter.mapMethodDesc(m.desc());
                String mojMethod = mappings.resolveMethodMojName(m.cls(), m.name(), m.desc());
                boolean clientOnly = isClientOnlyMethod(m, vanillaServerNodes, forgeNodes);
                BaseMethodData bmd = new BaseMethodData(m, interCls, interName, interDesc, mojMethod, clientOnly);
                MethodId sup = vanillaToSupersededForge.get(m);
                if (sup != null) {
                    bmd.supersededForgeSig = sup.name() + sup.desc();
                }
                return bmd;
            });
        };

        try (ZipFile ud = new ZipFile(FORGE_USERDEV_JAR.toFile())) {
            ZipEntry atEntry = ud.getEntry("ats/accesstransformer.cfg");
            String atText = new String(ud.getInputStream(atEntry).readAllBytes(), StandardCharsets.UTF_8);
            for (String rawLine : atText.split("\r?\n")) {
                String clean = rawLine.contains("#") ? rawLine.substring(0, rawLine.indexOf('#')).trim() : rawLine.trim();
                if (clean.isEmpty()) continue;
                rawAts.add(clean);
                String[] parts = clean.split("\\s+");
                String mojCls = parts[1].replace('.', '/');
                if (parts.length >= 3) {
                    atByMemberKey.put(mojCls + "#" + parts[2], clean);
                } else {
                    atByMemberKey.put(mojCls, clean);
                }
            }

            List<ZipEntry> patchEntries = new ArrayList<>();
            Enumeration<? extends ZipEntry> en = ud.entries();
            while (en.hasMoreElements()) {
                ZipEntry ze = en.nextElement();
                if (ze.getName().startsWith("patches/") && ze.getName().endsWith(".java.patch")) {
                    patchEntries.add(ze);
                }
            }
            patchEntries.sort(Comparator.comparing(ZipEntry::getName));

            for (ZipEntry ze : patchEntries) {
                patchFileCount++;
                String patchPath = ze.getName();
                String topClass = patchPath.substring("patches/".length(), patchPath.length() - ".java.patch".length());
                String text = new String(ud.getInputStream(ze).readAllBytes(), StandardCharsets.UTF_8);
                List<String> family = forgeByTop.getOrDefault(topClass, Collections.emptyList());

                boolean hasRenumberedAnon = false;
                for (String cls : family) {
                    if (isPureAnonymousSegment(cls) && vanillaNodes.containsKey(cls) && forgeNodes.containsKey(cls)) {
                        if (!Objects.equals(vanillaNodes.get(cls).superName, forgeNodes.get(cls).superName)) {
                            hasRenumberedAnon = true;
                            break;
                        }
                    }
                }

                List<LineCluster> clusters = buildTightMethodClusters(family, vanillaNodes, forgeNodes, outerResolver);

                int delta = 0;
                String[] lines = text.split("\r?\n", -1);
                int idx = 0;
                int hunkNo = 0;
                while (idx < lines.length) {
                    Matcher hm = HUNK_HEADER.matcher(lines[idx]);
                    if (!hm.matches()) {
                        idx++;
                        continue;
                    }
                    hunkNo++;
                    totalHunks++;
                    int oldStart = Integer.parseInt(hm.group(1));
                    int oldCount = hm.group(2) != null ? Integer.parseInt(hm.group(2)) : 1;
                    int newCount = hm.group(4) != null ? Integer.parseInt(hm.group(4)) : 1;

                    int curOld = oldStart;
                    int curNew = oldStart + delta;
                    idx++;

                    int editIdx = 0;
                    while (idx < lines.length && !lines[idx].startsWith("@@ ") && !lines[idx].startsWith("--- ")) {
                        String l = lines[idx];
                        if (l.startsWith("\\") || (l.isEmpty() && idx == lines.length - 1)) {
                            idx++;
                            continue;
                        }
                        if (!l.startsWith("+") && !l.startsWith("-")) {
                            curOld++;
                            curNew++;
                            idx++;
                            continue;
                        }

                        editIdx++;
                        int editOldStart = curOld;
                        int editNewStart = curNew;
                        List<String> delLines = new ArrayList<>();
                        List<Integer> delAnchorNewLines = new ArrayList<>();
                        List<String> addLines = new ArrayList<>();
                        List<Integer> addNewLines = new ArrayList<>();

                        while (idx < lines.length && !lines[idx].startsWith("@@ ") && !lines[idx].startsWith("--- ")) {
                            String el = lines[idx];
                            if (el.startsWith("\\")) {
                                idx++;
                                continue;
                            }
                            if (el.startsWith("+")) {
                                addLines.add(el.substring(1));
                                addNewLines.add(curNew);
                                curNew++;
                                idx++;
                            } else if (el.startsWith("-")) {
                                delLines.add(el.substring(1));
                                delAnchorNewLines.add(curNew);
                                curOld++;
                                idx++;
                            } else {
                                break;
                            }
                        }
                        int editOldCount = delLines.size();
                        int editNewCount = addLines.size();
                        String baseEditId = patchPath + "#" + hunkNo + "." + editIdx;

                        int trimStart = 0;
                        while (trimStart < delLines.size() && trimStart < addLines.size()
                                && delLines.get(trimStart).trim().equals(addLines.get(trimStart).trim())) {
                            trimStart++;
                        }
                        int trimEnd = 0;
                        while (trimEnd < (delLines.size() - trimStart) && trimEnd < (addLines.size() - trimStart)
                                && delLines.get(delLines.size() - 1 - trimEnd).trim()
                                   .equals(addLines.get(addLines.size() - 1 - trimEnd).trim())) {
                            trimEnd++;
                        }
                        List<String> effDel = delLines.subList(trimStart, delLines.size() - trimEnd);
                        List<String> effAdd = addLines.subList(trimStart, addLines.size() - trimEnd);
                        List<Integer> effAddNewLines = addNewLines.subList(trimStart, addNewLines.size() - trimEnd);
                        List<Integer> effDelAnchors = delAnchorNewLines.subList(trimStart, delAnchorNewLines.size() - trimEnd);

                        if (isSourceOnlyEdit(effDel, effAdd, hasRenumberedAnon)) {
                            nonQuestionEdits.add(new NonQuestionEdit(
                                    baseEditId, patchPath, hunkNo, editIdx,
                                    editOldStart, editOldCount, editNewStart, editNewCount,
                                    "source_only", "Non-executable source-only edit"));
                            continue;
                        }

                        Set<Integer> queryLines = new LinkedHashSet<>();
                        List<String> execTexts = new ArrayList<>();
                        for (int i = 0; i < effAdd.size(); i++) {
                            String txt = effAdd.get(i);
                            String t = txt.trim();
                            if (t.isEmpty() || t.startsWith("import ") || t.startsWith("package ")
                                    || t.startsWith("//") || t.startsWith("/*") || t.startsWith("*") || t.endsWith("*/")) {
                                continue;
                            }
                            if (isPureTypeHeaderLine(t)) continue;
                            execTexts.add(txt);
                            queryLines.add(effAddNewLines.get(i));
                        }
                        if (queryLines.isEmpty() && !effDel.isEmpty()) {
                            for (int i = 0; i < effDel.size(); i++) {
                                String txt = effDel.get(i);
                                String t = txt.trim();
                                if (t.isEmpty() || t.startsWith("import ") || t.startsWith("package ")
                                        || t.startsWith("//") || t.startsWith("/*") || t.startsWith("*") || t.endsWith("*/")) {
                                    continue;
                                }
                                if (isPureTypeHeaderLine(t)) continue;
                                execTexts.add(txt);
                                int anchor = effDelAnchors.get(i);
                                queryLines.add(anchor);
                                if (anchor > 1) queryLines.add(anchor - 1);
                            }
                        }

                        TreeSet<MethodId> hitOuterVanilla = new TreeSet<>();
                        TreeSet<MethodId> hitRawMembers = new TreeSet<>();
                        boolean hitNonVanillaMember = false;

                        for (int ln : queryLines) {
                            List<LineCluster> exact = new ArrayList<>();
                            List<LineCluster> covering = new ArrayList<>();
                            for (LineCluster lc : clusters) {
                                if (lc.exactLines().contains(ln)) exact.add(lc);
                                else if (ln >= lc.startLine() && ln <= lc.endLine()) covering.add(lc);
                            }
                            List<LineCluster> pickFrom = !exact.isEmpty() ? exact : covering;
                            if (!pickFrom.isEmpty()) {
                                pickFrom.sort(Comparator.comparingInt(LineCluster::span).thenComparing(LineCluster::method));
                                int minSpan = pickFrom.get(0).span();
                                for (LineCluster lc : pickFrom) {
                                    if (lc.span() == minSpan) {
                                        hitRawMembers.add(lc.method());
                                    }
                                }
                            }
                        }

                        if (hitRawMembers.isEmpty() && !execTexts.isEmpty()) {
                            for (int ln : queryLines) {
                                for (LineCluster lc : clusters) {
                                    if (lc.headerMatchAllowed() && ln >= lc.startLine() - 2 && ln < lc.startLine()) {
                                        for (String et : execTexts) {
                                            if (et.contains("(") && !isPureTypeHeaderLine(et)) {
                                                hitRawMembers.add(lc.method());
                                            }
                                        }
                                    }
                                }
                            }
                            for (String cls : family) {
                                ClassNode fcn = forgeNodes.get(cls);
                                if (fcn == null) continue;
                                for (MethodNode fmn : fcn.methods) {
                                    if (fmn.instructions != null && fmn.instructions.size() > 0) continue;
                                    for (String et : execTexts) {
                                        if (containsIdentifierCall(et, fmn.name)) {
                                            hitRawMembers.add(new MethodId(cls, fmn.name, fmn.desc));
                                        }
                                    }
                                }
                            }
                        }

                        for (MethodId rawHit : hitRawMembers) {
                            MethodId outer = outerResolver.resolve(rawHit);
                            if (isOuterVanillaMethod.test(outer)) {
                                MethodId canon = canonicalVanillaMethod.apply(outer);
                                hitOuterVanilla.add(canon);
                                if (!rawHit.equals(canon) && !inPlaceSupersededToVanilla.containsKey(rawHit)) {
                                    collapsedByOuter.computeIfAbsent(canon, k -> new TreeSet<>()).add(rawHit);
                                }
                            } else {
                                hitNonVanillaMember = true;
                            }
                        }

                        if (!hitOuterVanilla.isEmpty()) {
                            boolean multi = hitOuterVanilla.size() > 1;
                            for (MethodId target : hitOuterVanilla) {
                                String cid = multi ? (baseEditId + "@" + target.key()) : baseEditId;
                                BaseMethodData bmd = ensureBaseMethod.apply(target);
                                bmd.changes.add(new ChangeUnit(
                                        cid, "patch_edit", patchPath, hunkNo, editIdx,
                                        editOldStart, editOldCount, editNewStart, editNewCount,
                                        effAdd.size(), effDel.size(), target
                                ));
                            }
                        } else {
                            String cat = classifyNonQuestionCategory(family, effDel, effAdd, hitNonVanillaMember,
                                    addedClasses, superChanges, addedInterfaces, addedFields, addedMethods);
                            nonQuestionEdits.add(new NonQuestionEdit(
                                    baseEditId, patchPath, hunkNo, editIdx,
                                    editOldStart, editOldCount, editNewStart, editNewCount,
                                    cat, summarizeFirstLine(effAdd, effDel)
                            ));
                        }
                    }
                    delta += (newCount - oldCount);
                }
            }
        }

        // 3. Bytecode Cross-Check & Structural Cascades
        for (Map.Entry<String, String> sc : superChanges.entrySet()) {
            String cls = sc.getKey();
            ClassNode vcn = vanillaNodes.get(cls);
            ClassNode fcn = forgeNodes.get(cls);
            if (vcn == null || fcn == null) continue;
            for (MethodNode fmn : fcn.methods) {
                if (!"<init>".equals(fmn.name) || findMethod(vcn, fmn.name, fmn.desc) == null) continue;
                if (!invokesSuperInit(fmn, sc.getValue())) continue;
                MethodId mid = new MethodId(cls, fmn.name, fmn.desc);
                BaseMethodData bmd = ensureBaseMethod.apply(mid);
                if (bmd.changes.isEmpty()) {
                    bmd.changes.add(new ChangeUnit(
                            "structural:super_change@" + mid.key(), "super_init_cascade",
                            "patches/" + topClassName(cls) + ".java.patch", 0, 0,
                            0, 0, 0, 0, 0, 0, mid
                    ));
                }
            }
        }

        for (Map.Entry<String, Map<String, String[]>> ce : changedFields.entrySet()) {
            String fieldOwner = ce.getKey();
            for (Map.Entry<String, String[]> fe : ce.getValue().entrySet()) {
                String fname = fe.getKey();
                String oldDesc = fe.getValue()[0];
                String newDesc = fe.getValue()[1];
                for (String cls : new TreeSet<>(forgeByTop.keySet())) {
                    if (!vanillaNodes.containsKey(cls) && forgeByTop.get(cls).stream().noneMatch(vanillaNodes::containsKey)) continue;
                    for (String memberCls : forgeByTop.get(cls)) {
                        ClassNode vcn = vanillaNodes.get(memberCls);
                        ClassNode fcn = forgeNodes.get(memberCls);
                        if (vcn == null || fcn == null) continue;
                        for (MethodNode vmn : vcn.methods) {
                            MethodNode fmn = findMethod(fcn, vmn.name, vmn.desc);
                            boolean hitOld = accessesField(vmn, fieldOwner, fname, oldDesc);
                            boolean hitNew = fmn != null && accessesField(fmn, fieldOwner, fname, newDesc);
                            if (!hitOld && !hitNew) continue;
                            MethodId rawId = new MethodId(memberCls, vmn.name, vmn.desc);
                            MethodId outer = outerResolver.resolve(rawId);
                            if (!isOuterVanillaMethod.test(outer)) continue;
                            MethodId canon = canonicalVanillaMethod.apply(outer);
                            BaseMethodData bmd = ensureBaseMethod.apply(canon);
                            if (!rawId.equals(canon)) {
                                collapsedByOuter.computeIfAbsent(canon, k -> new TreeSet<>()).add(rawId);
                            }
                            if (bmd.changes.isEmpty()) {
                                bmd.changes.add(new ChangeUnit(
                                        "structural:changed_field:" + fieldOwner + "." + fname + "@" + canon.key(),
                                        "field_desc_cascade",
                                        "patches/" + topClassName(canon.cls()) + ".java.patch", 0, 0,
                                        0, 0, 0, 0, 0, 0, canon
                                ));
                            }
                        }
                    }
                }
            }
        }

        for (Map.Entry<MethodId, MethodId> se : vanillaToSupersededForge.entrySet()) {
            MethodId vId = se.getKey();
            BaseMethodData bmd = ensureBaseMethod.apply(vId);
            if (bmd.changes.isEmpty()) {
                bmd.changes.add(new ChangeUnit(
                        "structural:superseded_sig@" + vId.key(), "field_desc_cascade",
                        "patches/" + topClassName(vId.cls()) + ".java.patch", 0, 0,
                        0, 0, 0, 0, 0, 0, vId
                ));
            }
        }

        try (ZipFile ud = new ZipFile(FORGE_USERDEV_JAR.toFile())) {
            Enumeration<? extends ZipEntry> en = ud.entries();
            Set<String> patchedTops = new TreeSet<>();
            while (en.hasMoreElements()) {
                ZipEntry ze = en.nextElement();
                if (ze.getName().startsWith("patches/") && ze.getName().endsWith(".java.patch")) {
                    patchedTops.add(ze.getName().substring("patches/".length(), ze.getName().length() - ".java.patch".length()));
                }
            }
            for (String top : patchedTops) {
                for (String cls : forgeByTop.getOrDefault(top, Collections.emptyList())) {
                    ClassNode fcn = forgeNodes.get(cls);
                    ClassNode vcn = vanillaNodes.get(cls);
                    if (fcn == null) continue;
                    if (vcn != null && isPureAnonymousSegment(cls) && !Objects.equals(vcn.superName, fcn.superName)) continue;
                    for (MethodNode fmn : fcn.methods) {
                        MethodId rawId = new MethodId(cls, fmn.name, fmn.desc);
                        MethodId outer = outerResolver.resolve(rawId);
                        if (!isOuterVanillaMethod.test(outer)) continue;
                        MethodId canon = canonicalVanillaMethod.apply(outer);
                        if (baseMethods.containsKey(canon)) {
                            if (!rawId.equals(canon) && hasNewForgeOrAddedRefs(vcn != null ? findMethod(vcn, fmn.name, fmn.desc) : null,
                                    fmn, forgeNodes, vanillaNodes, addedFields, addedMethods)) {
                                collapsedByOuter.computeIfAbsent(canon, k -> new TreeSet<>()).add(rawId);
                            }
                            continue;
                        }
                        MethodNode vmn = vcn != null ? findMethod(vcn, fmn.name, fmn.desc) : null;
                        if (hasNewForgeOrAddedRefs(vmn, fmn, forgeNodes, vanillaNodes, addedFields, addedMethods)) {
                            BaseMethodData bmd = ensureBaseMethod.apply(canon);
                            if (!rawId.equals(canon)) {
                                collapsedByOuter.computeIfAbsent(canon, k -> new TreeSet<>()).add(rawId);
                            }
                            bmd.changes.add(new ChangeUnit(
                                    "bytecode:forge_ref@" + canon.key(), "bytecode_crosscheck",
                                    "patches/" + top + ".java.patch", 0, 0,
                                    0, 0, 0, 0, 0, 0, canon
                            ));
                        }
                    }
                }
            }
        }

        for (BaseMethodData bmd : baseMethods.values()) {
            TreeSet<MethodId> known = collapsedByOuter.get(bmd.id);
            if (known != null) bmd.collapsedMembers.addAll(known);
        }
        for (String cls : new TreeSet<>(forgeNodes.keySet())) {
            ClassNode fcn = forgeNodes.get(cls);
            ClassNode vcn = vanillaNodes.get(cls);
            if (vcn != null && isPureAnonymousSegment(cls) && !Objects.equals(vcn.superName, fcn.superName)) continue;
            boolean anonCls = isAnonOrLocalOrSyntheticClass(cls, forgeNodes, vanillaNodes);
            for (MethodNode fmn : fcn.methods) {
                if (!anonCls && !isSyntheticOrLambdaMethod(fmn)) continue;
                MethodId raw = new MethodId(cls, fmn.name, fmn.desc);
                MethodId outer = canonicalVanillaMethod.apply(outerResolver.resolve(raw));
                BaseMethodData bmd = baseMethods.get(outer);
                if (bmd != null && !raw.equals(bmd.id)) {
                    bmd.collapsedMembers.add(raw);
                }
            }
        }

        // 4. Cross-check & attach conflicts from patches/conflicts.json
        JsonObject conflictsRoot = JsonParser.parseString(Files.readString(CONFLICTS_PATH, StandardCharsets.UTF_8)).getAsJsonObject();
        Map<String, BaseMethodData> baseByInterKey = new HashMap<>();
        for (BaseMethodData bmd : baseMethods.values()) {
            baseByInterKey.put(bmd.interKey(), bmd);
        }
        Map<String, BaseMethodData> collapsedInterToBase = new HashMap<>();
        for (Map<String, ClassNode> nodeMap : Arrays.asList(forgeNodes, vanillaNodes)) {
            for (ClassNode cn : nodeMap.values()) {
                boolean anonCls = isAnonOrLocalOrSyntheticClass(cn.name, forgeNodes, vanillaNodes);
                for (MethodNode mn : cn.methods) {
                    if (!anonCls && !isSyntheticOrLambdaMethod(mn)) continue;
                    MethodId raw = new MethodId(cn.name, mn.name, mn.desc);
                    MethodId outer = canonicalVanillaMethod.apply(outerResolver.resolve(raw));
                    BaseMethodData bmd = baseMethods.get(outer);
                    if (bmd != null) {
                        String iKey = mappings.mapClass(cn.name) + "#"
                                + srgToInter.mapMethodName(cn.name, mn.name, mn.desc)
                                + srgToInter.mapMethodDesc(mn.desc);
                        collapsedInterToBase.putIfAbsent(iKey, bmd);
                    }
                }
            }
        }
        for (Map.Entry<MethodId, MethodId> se : inPlaceSupersededToVanilla.entrySet()) {
            BaseMethodData bmd = baseMethods.get(se.getValue());
            if (bmd != null) {
                MethodId fId = se.getKey();
                String iKey = mappings.mapClass(fId.cls()) + "#"
                        + srgToInter.mapMethodName(fId.cls(), fId.name(), fId.desc())
                        + srgToInter.mapMethodDesc(fId.desc());
                collapsedInterToBase.putIfAbsent(iKey, bmd);
            }
        }

        Map<MethodId, JsonObject> addedMethodConflicts = new HashMap<>();
        int coveredActiveConflicts = 0;
        int totalActiveConflicts = 0;
        for (JsonElement el : conflictsRoot.getAsJsonArray("conflicts")) {
            JsonObject co = el.getAsJsonObject();
            String mInter = co.get("method_inter").getAsString();
            boolean active = co.get("active").getAsBoolean();
            boolean renderOnly = co.get("render_only").getAsBoolean();
            boolean hasRender = co.get("has_render_conflict").getAsBoolean();
            String mojCls = co.get("moj_class").getAsString();
            String srgM = co.get("srg_method").getAsString();
            String descMoj = co.get("desc_moj").getAsString();
            if (active) totalActiveConflicts++;

            BaseMethodData bmd = baseByInterKey.get(mInter);
            if (bmd == null) bmd = collapsedInterToBase.get(mInter);

            if (bmd != null) {
                if (active) {
                    bmd.activeConflict = true;
                    bmd.conflictMethodKeys.add(mojCls + "#" + srgM + descMoj);
                    coveredActiveConflicts++;
                } else if (renderOnly) {
                    bmd.renderOnlyConflict = true;
                }
                if (hasRender) bmd.hasRenderConflict = true;
                for (JsonElement modEl : co.getAsJsonArray("mods")) {
                    bmd.conflictMods.add(modEl.getAsString());
                }
            } else {
                MethodId amId = new MethodId(mojCls, srgM, descMoj);
                if (addedMethods.contains(amId)) {
                    addedMethodConflicts.put(amId, co);
                    if (active) coveredActiveConflicts++;
                } else if (active) {
                    MethodId rawId = new MethodId(mojCls, srgM, descMoj);
                    MethodId outer = canonicalVanillaMethod.apply(outerResolver.resolve(rawId));
                    if (isOuterVanillaMethod.test(outer)) {
                        BaseMethodData forced = ensureBaseMethod.apply(outer);
                        if (!rawId.equals(outer)) forced.collapsedMembers.add(rawId);
                        if (forced.changes.isEmpty()) {
                            forced.changes.add(new ChangeUnit(
                                    "conflict_entry@" + outer.key(), "bytecode_crosscheck",
                                    "patches/" + topClassName(outer.cls()) + ".java.patch", 0, 0,
                                    0, 0, 0, 0, 0, 0, outer
                            ));
                        }
                        forced.activeConflict = true;
                        forced.conflictMethodKeys.add(mojCls + "#" + srgM + descMoj);
                        if (hasRender) forced.hasRenderConflict = true;
                        for (JsonElement modEl : co.getAsJsonArray("mods")) forced.conflictMods.add(modEl.getAsString());
                        baseByInterKey.put(forced.interKey(), forced);
                        coveredActiveConflicts++;
                    } else {
                        throw new IllegalStateException("Uncovered active conflict in patches/conflicts.json: " + mInter + " (" + rawId.key() + ")");
                    }
                }
            }
        }
        if (coveredActiveConflicts != totalActiveConflicts) {
            throw new IllegalStateException("Active conflict coverage mismatch: " + coveredActiveConflicts + " / " + totalActiveConflicts);
        }

        // 5. Extract Bytecode Symbols, Added References & Forge API Calls
        Map<MethodId, List<MethodNode>> forgeBodyCache = new HashMap<>();
        Map<MethodId, List<MethodNode>> vanillaBodyCache = new HashMap<>();

        for (BaseMethodData bmd : baseMethods.values()) {
            String cls = bmd.id.cls();
            if (superChanges.containsKey(cls)) {
                bmd.superChanges.add(cls + "->" + superChanges.get(cls));
            }
            if (addedInterfaces.containsKey(cls)) {
                for (String iface : addedInterfaces.get(cls)) {
                    bmd.addedInterfacesOnClass.add(cls + "->" + iface);
                }
            }
            if (d17.enumExtenderClasses.contains(cls)) {
                bmd.d17Transforms.add("runtime_enum_extender:" + cls);
            }
            if (d17.objectHolderVanillaClasses.containsKey(cls)) {
                bmd.d17Transforms.add("object_holder_definalize:" + cls);
            }
            if (atByMemberKey.containsKey(cls)) {
                bmd.accessTransformersUsed.add(atByMemberKey.get(cls));
            }
            String selfAtKey = cls + "#" + bmd.id.name() + bmd.id.desc();
            if (atByMemberKey.containsKey(selfAtKey)) {
                bmd.accessTransformersUsed.add(atByMemberKey.get(selfAtKey));
            }

            List<MethodId> bodyIds = new ArrayList<>();
            MethodId forgeSelf = vanillaToSupersededForge.getOrDefault(bmd.id, bmd.id);
            bodyIds.add(forgeSelf);
            bodyIds.addAll(bmd.collapsedMembers);

            List<MethodNode> fBody = new ArrayList<>();
            for (MethodId mid : bodyIds) {
                if (addedClasses.contains(mid.cls())) {
                    bmd.addedClassesReferenced.add(mid.cls());
                }
                TreeSet<String> cms = d17.coremodsByMethod.get(mid);
                if (cms != null) {
                    for (String cm : cms) bmd.d17Transforms.add("coremod:" + cm + ":" + mid.key());
                }
                ClassNode fcn = forgeNodes.get(mid.cls());
                MethodNode fmn = findMethod(fcn, mid.name(), mid.desc());
                if (fmn != null) fBody.add(fmn);
            }
            forgeBodyCache.put(bmd.id, fBody);

            List<MethodNode> vBody = new ArrayList<>();
            ClassNode selfVcn = vanillaNodes.get(bmd.id.cls());
            MethodNode selfVmn = findMethod(selfVcn, bmd.id.name(), bmd.id.desc());
            if (selfVmn != null) vBody.add(selfVmn);
            for (MethodId mid : bmd.collapsedMembers) {
                ClassNode vcn = vanillaNodes.get(mid.cls());
                MethodNode vmn = findMethod(vcn, mid.name(), mid.desc());
                if (vmn != null) vBody.add(vmn);
            }
            vanillaBodyCache.put(bmd.id, vBody);

            for (MethodNode mn : fBody) {
                if (mn.instructions == null) continue;
                for (AbstractInsnNode insn = mn.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                    if (insn instanceof FieldInsnNode fi) {
                        if (addedClasses.contains(fi.owner)) {
                            bmd.addedClassesReferenced.add(fi.owner);
                        }
                        FieldId af = resolveAddedFieldTarget(fi.owner, fi.name, fi.desc, forgeNodes, addedFields);
                        if (af != null) {
                            boolean isWrite = (fi.getOpcode() == Opcodes.PUTFIELD || fi.getOpcode() == Opcodes.PUTSTATIC);
                            if (isWrite) bmd.addedFieldsWritten.add(af.key());
                            else bmd.addedFieldsRead.add(af.key());
                        }
                        Map<String, String[]> cfMap = changedFields.get(fi.owner);
                        if (cfMap != null && cfMap.containsKey(fi.name)) {
                            bmd.changedFieldsAccessed.add(fi.owner + "." + fi.name);
                        }
                        String atField = atByMemberKey.get(fi.owner + "#" + fi.name);
                        if (atField != null) bmd.accessTransformersUsed.add(atField);
                    } else if (insn instanceof MethodInsnNode mi) {
                        inspectMethodTarget(bmd, mi.owner, mi.name, mi.desc,
                                forgeNodes, vanillaNodes, addedClasses, addedMethods, atByMemberKey, d17);
                    } else if (insn instanceof InvokeDynamicInsnNode indy && indy.bsmArgs != null) {
                        for (Object arg : indy.bsmArgs) {
                            if (arg instanceof Handle h) {
                                inspectMethodTarget(bmd, h.getOwner(), h.getName(), h.getDesc(),
                                        forgeNodes, vanillaNodes, addedClasses, addedMethods, atByMemberKey, d17);
                            }
                        }
                    } else if (insn instanceof TypeInsnNode ti) {
                        String tCls = ti.desc.startsWith("[") ? Type.getType(ti.desc).getElementType().getInternalName() : ti.desc;
                        if (addedClasses.contains(tCls)) bmd.addedClassesReferenced.add(tCls);
                        if (d17.capabilityTokenClasses.contains(tCls)) bmd.d17Transforms.add("capability_token_subclass:" + tCls);
                        if (atByMemberKey.containsKey(tCls)) bmd.accessTransformersUsed.add(atByMemberKey.get(tCls));
                    }
                }
            }
        }

        for (Map.Entry<MethodId, JsonObject> ace : addedMethodConflicts.entrySet()) {
            MethodId am = ace.getKey();
            JsonObject co = ace.getValue();
            BaseMethodData host = null;
            for (BaseMethodData cand : baseMethods.values()) {
                if (cand.id.cls().equals(am.cls())) {
                    if (cand.addedMethodsCalled.contains(am.key())) { host = cand; break; }
                    if (host == null || (cand.activeConflict && !host.activeConflict)) host = cand;
                }
            }
            if (host != null) {
                host.addedMethodsCalled.add(am.key());
                if (co.get("active").getAsBoolean()) {
                    host.activeConflict = true;
                    host.conflictMethodKeys.add(am.key());
                }
                for (JsonElement modEl : co.getAsJsonArray("mods")) host.conflictMods.add(modEl.getAsString());
            }
        }

        // 6. D7 Merging
        List<BaseMethodData> baseList = new ArrayList<>(baseMethods.values());
        int nBase = baseList.size();

        UnionFind d7Uf = new UnionFind(nBase);
        Map<String, List<Integer>> symbolUsers = new TreeMap<>();

        for (int i = 0; i < nBase; i++) {
            BaseMethodData bmd = baseList.get(i);
            Set<String> allFields = new TreeSet<>(bmd.addedFieldsRead);
            allFields.addAll(bmd.addedFieldsWritten);
            for (String f : allFields) {
                symbolUsers.computeIfAbsent("added_field:" + f, k -> new ArrayList<>()).add(i);
            }
            for (String m : bmd.addedMethodsCalled) {
                symbolUsers.computeIfAbsent("added_method:" + m, k -> new ArrayList<>()).add(i);
            }
            for (String sc : bmd.superChanges) {
                symbolUsers.computeIfAbsent("super_change:" + sc, k -> new ArrayList<>()).add(i);
            }
        }

        for (Map.Entry<String, List<Integer>> e : symbolUsers.entrySet()) {
            List<Integer> users = e.getValue();
            if (users.size() >= 2) {
                int first = users.get(0);
                for (int k = 1; k < users.size(); k++) {
                    d7Uf.union(first, users.get(k));
                }
            }
        }

        // Alternative Diagnostic: Merge ONLY when writing and reading the SAME Forge-added field
        UnionFind fieldRwUf = new UnionFind(nBase);
        Map<String, List<Integer>> writersByField = new TreeMap<>();
        Map<String, List<Integer>> readersByField = new TreeMap<>();
        for (int i = 0; i < nBase; i++) {
            BaseMethodData bmd = baseList.get(i);
            for (String f : bmd.addedFieldsWritten) writersByField.computeIfAbsent(f, k -> new ArrayList<>()).add(i);
            for (String f : bmd.addedFieldsRead) readersByField.computeIfAbsent(f, k -> new ArrayList<>()).add(i);
        }
        int activeRwFieldsCount = 0;
        for (FieldId af : addedFields) {
            String fk = af.key();
            List<Integer> ws = writersByField.getOrDefault(fk, Collections.emptyList());
            List<Integer> rs = readersByField.getOrDefault(fk, Collections.emptyList());
            if (!ws.isEmpty() && !rs.isEmpty()) {
                Set<Integer> both = new TreeSet<>(ws);
                both.addAll(rs);
                if (both.size() >= 2) {
                    activeRwFieldsCount++;
                    Iterator<Integer> it = both.iterator();
                    int first = it.next();
                    while (it.hasNext()) fieldRwUf.union(first, it.next());
                }
            }
        }
        Set<Integer> fieldRwRoots = new HashSet<>();
        for (int i = 0; i < nBase; i++) fieldRwRoots.add(fieldRwUf.find(i));
        int fieldRwOnlyQuestionCount = fieldRwRoots.size();

        Map<MethodId, TreeSet<String>> addedMethodWrites = new HashMap<>();
        Map<MethodId, TreeSet<String>> addedMethodReads = new HashMap<>();
        for (MethodId am : addedMethods) {
            ClassNode fcn = forgeNodes.get(am.cls());
            MethodNode fmn = findMethod(fcn, am.name(), am.desc());
            if (fmn == null || fmn.instructions == null) continue;
            for (AbstractInsnNode insn = fmn.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                if (insn instanceof FieldInsnNode fi) {
                    FieldId af = resolveAddedFieldTarget(fi.owner, fi.name, fi.desc, forgeNodes, addedFields);
                    if (af != null) {
                        if (fi.getOpcode() == Opcodes.PUTFIELD || fi.getOpcode() == Opcodes.PUTSTATIC) {
                            addedMethodWrites.computeIfAbsent(am, k -> new TreeSet<>()).add(af.key());
                        } else {
                            addedMethodReads.computeIfAbsent(am, k -> new TreeSet<>()).add(af.key());
                        }
                    }
                }
            }
        }
        UnionFind fieldRw1HopUf = new UnionFind(nBase);
        Map<String, Set<Integer>> w1Hop = new TreeMap<>();
        Map<String, Set<Integer>> r1Hop = new TreeMap<>();
        for (int i = 0; i < nBase; i++) {
            BaseMethodData bmd = baseList.get(i);
            for (String f : bmd.addedFieldsWritten) w1Hop.computeIfAbsent(f, k -> new TreeSet<>()).add(i);
            for (String f : bmd.addedFieldsRead) r1Hop.computeIfAbsent(f, k -> new TreeSet<>()).add(i);
            for (String mKey : bmd.addedMethodsCalled) {
                int h = mKey.indexOf('#');
                int p = mKey.indexOf('(', h);
                MethodId am = new MethodId(mKey.substring(0, h), mKey.substring(h + 1, p), mKey.substring(p));
                for (String f : addedMethodWrites.getOrDefault(am, new TreeSet<>())) w1Hop.computeIfAbsent(f, k -> new TreeSet<>()).add(i);
                for (String f : addedMethodReads.getOrDefault(am, new TreeSet<>())) r1Hop.computeIfAbsent(f, k -> new TreeSet<>()).add(i);
            }
        }
        for (FieldId af : addedFields) {
            String fk = af.key();
            Set<Integer> ws = w1Hop.getOrDefault(fk, Collections.emptySet());
            Set<Integer> rs = r1Hop.getOrDefault(fk, Collections.emptySet());
            if (!ws.isEmpty() && !rs.isEmpty()) {
                Set<Integer> both = new TreeSet<>(ws);
                both.addAll(rs);
                if (both.size() >= 2) {
                    Iterator<Integer> it = both.iterator();
                    int first = it.next();
                    while (it.hasNext()) fieldRw1HopUf.union(first, it.next());
                }
            }
        }
        Set<Integer> fieldRw1HopRoots = new HashSet<>();
        for (int i = 0; i < nBase; i++) fieldRw1HopRoots.add(fieldRw1HopUf.find(i));
        int fieldRw1HopQuestionCount = fieldRw1HopRoots.size();

        // 7. Assemble Merged Questions, Sort Canonically & Assign Deterministic IDs Q0001..QNNNN
        Map<Integer, List<Integer>> compMembers = new TreeMap<>();
        for (int i = 0; i < nBase; i++) {
            compMembers.computeIfAbsent(d7Uf.find(i), k -> new ArrayList<>()).add(i);
        }

        static_checkPartition(nBase, compMembers);

        List<List<BaseMethodData>> rawQuestions = new ArrayList<>();
        for (List<Integer> idxs : compMembers.values()) {
            List<BaseMethodData> ms = new ArrayList<>();
            for (int idx : idxs) ms.add(baseList.get(idx));
            ms.sort(Comparator.comparing(m -> m.id));
            rawQuestions.add(ms);
        }
        rawQuestions.sort(Comparator.comparing(ms -> ms.get(0).id));

        int nQuestions = rawQuestions.size();
        String[] qIds = new String[nQuestions];
        Map<MethodId, Integer> methodToQIdx = new HashMap<>();
        for (int qi = 0; qi < nQuestions; qi++) {
            qIds[qi] = String.format("Q%04d", qi + 1);
            for (BaseMethodData bmd : rawQuestions.get(qi)) {
                methodToQIdx.put(bmd.id, qi);
                MethodId sup = vanillaToSupersededForge.get(bmd.id);
                if (sup != null) methodToQIdx.put(sup, qi);
                for (MethodId col : bmd.collapsedMembers) methodToQIdx.put(col, qi);
            }
        }

        // 8. Compute Forge-Level Question Dependencies & Verify Acyclicity (DAG)
        List<TreeSet<Integer>> depGraph = new ArrayList<>(nQuestions);
        for (int qi = 0; qi < nQuestions; qi++) depGraph.add(new TreeSet<>());

        Map<String, Integer> changedFieldOwnerQ = new HashMap<>();
        for (Map.Entry<String, Map<String, String[]>> ce : changedFields.entrySet()) {
            String cls = ce.getKey();
            for (String fname : ce.getValue().keySet()) {
                String cfKey = cls + "." + fname;
                Integer ownerQi = null;
                for (int qi = 0; qi < nQuestions; qi++) {
                    for (BaseMethodData bmd : rawQuestions.get(qi)) {
                        if (bmd.id.cls().equals(cls) && "<init>".equals(bmd.id.name()) && bmd.changedFieldsAccessed.contains(cfKey)) {
                            ownerQi = qi;
                            break;
                        }
                    }
                    if (ownerQi != null) break;
                }
                if (ownerQi == null) {
                    for (int qi = 0; qi < nQuestions; qi++) {
                        for (BaseMethodData bmd : rawQuestions.get(qi)) {
                            if (bmd.id.cls().equals(cls) && bmd.changedFieldsAccessed.contains(cfKey)) {
                                ownerQi = qi;
                                break;
                            }
                        }
                        if (ownerQi != null) break;
                    }
                }
                if (ownerQi != null) changedFieldOwnerQ.put(cfKey, ownerQi);
            }
        }
        for (int qi = 0; qi < nQuestions; qi++) {
            for (BaseMethodData bmd : rawQuestions.get(qi)) {
                for (String cfKey : bmd.changedFieldsAccessed) {
                    Integer ownerQi = changedFieldOwnerQ.get(cfKey);
                    if (ownerQi != null && ownerQi != qi) {
                        depGraph.get(qi).add(ownerQi);
                    }
                }
            }
        }

        for (int qi = 0; qi < nQuestions; qi++) {
            for (BaseMethodData bmd : rawQuestions.get(qi)) {
                Set<MethodId> vanillaCalls = collectCalledMethods(vanillaBodyCache.get(bmd.id));
                Set<MethodId> forgeCalls = collectCalledMethods(forgeBodyCache.get(bmd.id));
                for (MethodId target : forgeCalls) {
                    if (vanillaCalls.contains(target)) continue;
                    Integer targetQi = methodToQIdx.get(target);
                    if (targetQi != null && targetQi != qi) {
                        depGraph.get(qi).add(targetQi);
                    }
                }
            }
        }

        verifyDagNoCycles(depGraph, qIds);

        // 9. Serialize verifier/split/questions.json
        TreeMap<Integer, Integer> methodCountDist = new TreeMap<>();
        Map<String, Integer> difficultyCounts = new LinkedHashMap<>();
        difficultyCounts.put("易", 0);
        difficultyCounts.put("中", 0);
        difficultyCounts.put("难", 0);

        int landingReplaceCount = 0;
        int landingConflictCount = 0;
        int clientOnlyQuestions = 0;
        int commonQuestions = 0;
        int mixedSideQuestions = 0;
        int totalAtomicChanges = 0;

        JsonArray over8Arr = new JsonArray();
        JsonArray questionsArr = new JsonArray();

        for (int qi = 0; qi < nQuestions; qi++) {
            String qid = qIds[qi];
            List<BaseMethodData> ms = rawQuestions.get(qi);
            int mCount = ms.size();
            methodCountDist.merge(mCount, 1, Integer::sum);

            BaseMethodData primary = ms.get(0);
            TreeSet<String> mojClasses = new TreeSet<>();
            List<JsonObject> classesJson = new ArrayList<>();
            for (BaseMethodData bmd : ms) {
                if (mojClasses.add(bmd.id.cls())) {
                    JsonObject co = new JsonObject();
                    co.addProperty("moj", bmd.id.cls());
                    co.addProperty("inter", bmd.interOwner);
                    classesJson.add(co);
                }
            }

            boolean allClient = true;
            boolean anyClient = false;
            int activeConfMethodCount = 0;
            boolean anyRenderOnlyConf = false;
            boolean anyRenderConf = false;
            TreeSet<String> allConfMods = new TreeSet<>();
            TreeSet<String> allConfMethodKeys = new TreeSet<>();

            List<ChangeUnit> qChanges = new ArrayList<>();
            TreeSet<String> qAddedFields = new TreeSet<>();
            TreeSet<String> qAddedMethods = new TreeSet<>();
            TreeSet<String> qAddedIfaces = new TreeSet<>();
            TreeSet<String> qSuperChanges = new TreeSet<>();
            TreeSet<String> qAddedClasses = new TreeSet<>();
            TreeSet<String> qChangedFields = new TreeSet<>();
            TreeSet<String> qAts = new TreeSet<>();
            TreeSet<String> qD17 = new TreeSet<>();
            TreeSet<String> qCalledForge = new TreeSet<>();

            Map<String, Integer> internalSymbolCounts = new TreeMap<>();
            for (BaseMethodData bmd : ms) {
                if (bmd.clientOnly) anyClient = true;
                else allClient = false;
                if (bmd.activeConflict) activeConfMethodCount++;
                if (bmd.renderOnlyConflict) anyRenderOnlyConf = true;
                if (bmd.hasRenderConflict) anyRenderConf = true;
                allConfMods.addAll(bmd.conflictMods);
                allConfMethodKeys.addAll(bmd.conflictMethodKeys);

                qChanges.addAll(bmd.changes);

                Set<String> mFields = new TreeSet<>(bmd.addedFieldsRead);
                mFields.addAll(bmd.addedFieldsWritten);
                qAddedFields.addAll(mFields);
                for (String f : mFields) internalSymbolCounts.merge("added_field:" + f, 1, Integer::sum);

                qAddedMethods.addAll(bmd.addedMethodsCalled);
                for (String m : bmd.addedMethodsCalled) internalSymbolCounts.merge("added_method:" + m, 1, Integer::sum);

                qSuperChanges.addAll(bmd.superChanges);
                for (String sc : bmd.superChanges) internalSymbolCounts.merge("super_change:" + sc, 1, Integer::sum);

                qAddedIfaces.addAll(bmd.addedInterfacesOnClass);
                qAddedClasses.addAll(bmd.addedClassesReferenced);
                qChangedFields.addAll(bmd.changedFieldsAccessed);
                qAts.addAll(bmd.accessTransformersUsed);
                qD17.addAll(bmd.d17Transforms);
                qCalledForge.addAll(bmd.calledForgeMethods);
            }

            TreeSet<String> mergeSymbols = new TreeSet<>();
            if (ms.size() >= 2) {
                for (Map.Entry<String, Integer> ise : internalSymbolCounts.entrySet()) {
                    if (ise.getValue() >= 2) mergeSymbols.add(ise.getKey());
                }
            }

            qChanges.sort(Comparator.comparing(c -> c.id));
            totalAtomicChanges += qChanges.size();

            int totalDiffLines = 0;
            for (ChangeUnit cu : qChanges) totalDiffLines += (cu.addedLines + cu.deletedLines);

            String side;
            if (allClient) { side = "client"; clientOnlyQuestions++; }
            else if (!anyClient) { side = "common"; commonQuestions++; }
            else { side = "mixed"; mixedSideQuestions++; }
            boolean clientOnlyFlag = allClient;

            String landing = activeConfMethodCount > 0 ? "conflict" : "replace";
            String landingDetail;
            if (activeConfMethodCount > 0) {
                landingDetail = (activeConfMethodCount == ms.size()) ? "conflict" : "conflict_mixed";
                landingConflictCount++;
            } else {
                landingDetail = anyRenderOnlyConf ? "replace_render_only" : "replace";
                landingReplaceCount++;
            }

            boolean hasInitConflict = ms.stream().anyMatch(m -> m.activeConflict && "<init>".equals(m.id.name()));
            String difficulty;
            String difficultyReason;
            if ("conflict".equals(landing)) {
                if (activeConfMethodCount >= 2 || ms.size() >= 3
                        || !qChangedFields.isEmpty() || !qSuperChanges.isEmpty()
                        || hasInitConflict || anyRenderConf || totalDiffLines > 30) {
                    difficulty = "难";
                    difficultyReason = "conflict_complex(conf=" + activeConfMethodCount + ",methods=" + ms.size()
                            + ",lines=" + totalDiffLines + ",render=" + anyRenderConf
                            + ",struct=" + (!qChangedFields.isEmpty() || !qSuperChanges.isEmpty() || hasInitConflict) + ")";
                } else {
                    difficulty = "中";
                    difficultyReason = "conflict_single(lines=" + totalDiffLines + ",side=" + side + ")";
                }
            } else {
                if (ms.size() >= 4 || !qSuperChanges.isEmpty() || !qChangedFields.isEmpty()
                        || qChanges.size() >= 6 || totalDiffLines > 60) {
                    difficulty = "难";
                    difficultyReason = "replace_large_or_structural(methods=" + ms.size()
                            + ",changes=" + qChanges.size() + ",lines=" + totalDiffLines + ")";
                } else if (!"common".equals(side) || ms.size() >= 2 || qChanges.size() >= 3
                        || totalDiffLines > 15 || anyRenderOnlyConf) {
                    difficulty = "中";
                    difficultyReason = "replace_moderate(side=" + side + ",methods=" + ms.size()
                            + ",changes=" + qChanges.size() + ",lines=" + totalDiffLines + ")";
                } else {
                    difficulty = "易";
                    difficultyReason = "replace_simple_common(changes=" + qChanges.size() + ",lines=" + totalDiffLines + ")";
                }
            }
            difficultyCounts.merge(difficulty, 1, Integer::sum);

            if (ms.size() > 8) {
                JsonObject o8 = new JsonObject();
                o8.addProperty("id", qid);
                o8.addProperty("primary_class", primary.id.cls());
                o8.addProperty("class_count", classesJson.size());
                o8.addProperty("method_count", ms.size());
                o8.addProperty("landing", landing);
                o8.addProperty("difficulty", difficulty);
                JsonArray symArr = new JsonArray();
                mergeSymbols.forEach(symArr::add);
                o8.add("connecting_symbols", symArr);
                over8Arr.add(o8);
            }

            JsonObject qo = new JsonObject();
            qo.addProperty("id", qid);
            qo.addProperty("moj_class", primary.id.cls());
            qo.addProperty("inter_class", primary.interOwner);
            JsonArray clsArr = new JsonArray();
            classesJson.forEach(clsArr::add);
            qo.add("classes", clsArr);

            JsonArray mArr = new JsonArray();
            for (BaseMethodData bmd : ms) {
                JsonObject mo = new JsonObject();
                mo.addProperty("moj_class", bmd.id.cls());
                mo.addProperty("inter_class", bmd.interOwner);
                mo.addProperty("srg_method", bmd.id.name());
                mo.addProperty("moj_method", bmd.mojMethodName);
                mo.addProperty("inter_method", bmd.interName);
                mo.addProperty("desc_moj", bmd.id.desc());
                mo.addProperty("desc_inter", bmd.interDesc);
                if (bmd.supersededForgeSig != null) {
                    mo.addProperty("superseded_by_forge_sig", bmd.supersededForgeSig);
                }
                mo.addProperty("client_only", bmd.clientOnly);
                mo.addProperty("landing", bmd.activeConflict ? "conflict" : "replace");
                if (bmd.renderOnlyConflict) mo.addProperty("render_only_conflict", true);
                JsonArray colArr = new JsonArray();
                for (MethodId col : bmd.collapsedMembers) colArr.add(col.key());
                mo.add("collapsed_members", colArr);
                mArr.add(mo);
            }
            qo.add("methods", mArr);

            JsonArray chArr = new JsonArray();
            for (ChangeUnit cu : qChanges) {
                JsonObject co = new JsonObject();
                co.addProperty("id", cu.id);
                co.addProperty("kind", cu.kind);
                co.addProperty("patch_file", cu.patchFile);
                if (cu.hunkIndex > 0) {
                    co.addProperty("hunk_index", cu.hunkIndex);
                    co.addProperty("edit_index", cu.editIndex);
                    co.addProperty("old_start", cu.oldStart);
                    co.addProperty("old_count", cu.oldCount);
                    co.addProperty("new_start", cu.newStart);
                    co.addProperty("new_count", cu.newCount);
                    co.addProperty("added_lines", cu.addedLines);
                    co.addProperty("deleted_lines", cu.deletedLines);
                }
                co.addProperty("target_method", cu.targetMethod.key());
                chArr.add(co);
            }
            qo.add("changes", chArr);

            JsonObject symObj = new JsonObject();
            symObj.add("added_fields", toJsonArray(qAddedFields));
            symObj.add("added_methods", toJsonArray(qAddedMethods));
            symObj.add("added_interfaces", toJsonArray(qAddedIfaces));
            symObj.add("super_changes", toJsonArray(qSuperChanges));
            symObj.add("added_classes", toJsonArray(qAddedClasses));
            symObj.add("changed_fields", toJsonArray(qChangedFields));
            symObj.add("access_transformers", toJsonArray(qAts));
            symObj.add("d17_transforms", toJsonArray(qD17));
            symObj.add("merge_symbols", toJsonArray(mergeSymbols));
            qo.add("added_symbols", symObj);

            qo.add("called_forge_methods", toJsonArray(qCalledForge));
            qo.addProperty("client_only", clientOnlyFlag);
            qo.addProperty("has_client_methods", anyClient);
            qo.addProperty("side", side);
            qo.addProperty("has_render_conflict", anyRenderConf);
            qo.addProperty("has_render_only_conflict", anyRenderOnlyConf);

            JsonArray depArr = new JsonArray();
            for (int depIdx : depGraph.get(qi)) depArr.add(qIds[depIdx]);
            qo.add("dependencies", depArr);

            qo.addProperty("landing", landing);
            qo.addProperty("landing_detail", landingDetail);
            qo.add("conflict_methods", toJsonArray(allConfMethodKeys));
            qo.add("conflict_mods", toJsonArray(allConfMods));
            qo.addProperty("difficulty", difficulty);
            qo.addProperty("difficulty_reason", difficultyReason);

            questionsArr.add(qo);
        }

        JsonObject root = new JsonObject();
        JsonObject summary = new JsonObject();
        summary.addProperty("minecraft_version", "1.20.1");
        summary.addProperty("forge_version", "47.4.32");
        summary.addProperty("patch_files", patchFileCount);
        summary.addProperty("total_hunks", totalHunks);
        summary.addProperty("question_atomic_changes", totalAtomicChanges);
        summary.addProperty("non_question_edits", nonQuestionEdits.size());
        summary.addProperty("modified_outer_vanilla_methods", nBase);
        int totalCollapsed = baseMethods.values().stream().mapToInt(b -> b.collapsedMembers.size()).sum();
        summary.addProperty("collapsed_lambdas_and_inner_methods", totalCollapsed);
        summary.addProperty("total_questions", nQuestions);
        summary.addProperty("replace_questions", landingReplaceCount);
        summary.addProperty("conflict_questions", landingConflictCount);
        summary.addProperty("client_only_questions", clientOnlyQuestions);
        summary.addProperty("common_questions", commonQuestions);
        summary.addProperty("mixed_side_questions", mixedSideQuestions);

        JsonObject diffSummary = new JsonObject();
        for (Map.Entry<String, Integer> de : difficultyCounts.entrySet()) diffSummary.addProperty(de.getKey(), de.getValue());
        summary.add("difficulty_counts", diffSummary);

        JsonObject distObj = new JsonObject();
        for (Map.Entry<Integer, Integer> me : methodCountDist.entrySet()) distObj.addProperty(String.valueOf(me.getKey()), me.getValue());
        summary.add("method_count_distribution", distObj);

        summary.addProperty("questions_over_8_methods", over8Arr.size());
        summary.addProperty("field_rw_only_question_count", fieldRwOnlyQuestionCount);
        summary.addProperty("field_rw_1hop_question_count", fieldRw1HopQuestionCount);
        summary.addProperty("field_rw_active_fields", activeRwFieldsCount);
        root.add("summary", summary);

        JsonObject diffRules = new JsonObject();
        diffRules.addProperty("易", "landing == replace, side == common, method_count == 1, change_count <= 2, diff_lines <= 15, no super_change/changed_field/render_only_conflict");
        diffRules.addProperty("中", "(landing == replace and not 易 and not 难: e.g. client-side, 2..3 methods, 3..5 changes, 16..60 diff_lines, or render_only_conflict) OR (landing == conflict with 1 conflict method, <= 2 total methods, <= 30 diff_lines, and no super_change/changed_field/<init>_conflict/render_conflict)");
        diffRules.addProperty("难", "(landing == replace with method_count >= 4, change_count >= 6, diff_lines > 60, or super_change/changed_field) OR (landing == conflict with >= 2 conflict methods, >= 3 total methods, diff_lines > 30, super_change, changed_field, <init> conflict, or D3 render conflict)");
        root.add("difficulty_rules", diffRules);

        root.add("over_8_method_questions", over8Arr);

        JsonObject engineObj = new JsonObject();
        engineObj.add("added_classes", toJsonArray(addedClasses));
        JsonObject scObj = new JsonObject();
        superChanges.forEach(scObj::addProperty);
        engineObj.add("super_changes", scObj);
        JsonObject aiObj = new JsonObject();
        for (Map.Entry<String, TreeSet<String>> e : addedInterfaces.entrySet()) aiObj.add(e.getKey(), toJsonArray(e.getValue()));
        engineObj.add("added_interfaces_by_class", aiObj);
        TreeSet<String> afStrings = new TreeSet<>();
        for (FieldId af : addedFields) afStrings.add(af.key());
        engineObj.add("added_fields", toJsonArray(afStrings));
        TreeSet<String> amStrings = new TreeSet<>();
        for (MethodId am : addedMethods) amStrings.add(am.key());
        engineObj.add("added_methods", toJsonArray(amStrings));
        engineObj.addProperty("access_transformer_count", rawAts.size());

        JsonObject d17Obj = new JsonObject();
        JsonArray cmRecArr = new JsonArray();
        d17.coremodRecords.forEach(cmRecArr::add);
        d17Obj.add("coremods", cmRecArr);
        d17Obj.add("runtime_enum_extender", toJsonArray(d17.enumExtenderClasses));
        JsonObject ohv = new JsonObject();
        d17.objectHolderVanillaClasses.forEach(ohv::addProperty);
        d17Obj.add("object_holder_definalize_vanilla", ohv);
        JsonObject ohf = new JsonObject();
        d17.objectHolderForgeClasses.forEach(ohf::addProperty);
        d17Obj.add("object_holder_definalize_forge", ohf);
        d17Obj.add("capability_token_subclass", toJsonArray(d17.capabilityTokenClasses));
        engineObj.add("d17_launch_transforms", d17Obj);

        JsonArray nqeArr = new JsonArray();
        for (NonQuestionEdit nqe : nonQuestionEdits) {
            JsonObject no = new JsonObject();
            no.addProperty("id", nqe.id);
            no.addProperty("patch_file", nqe.patchFile);
            no.addProperty("hunk_index", nqe.hunkIndex);
            no.addProperty("edit_index", nqe.editIndex);
            no.addProperty("old_start", nqe.oldStart);
            no.addProperty("old_count", nqe.oldCount);
            no.addProperty("new_start", nqe.newStart);
            no.addProperty("new_count", nqe.newCount);
            no.addProperty("category", nqe.category);
            no.addProperty("detail", nqe.detail);
            nqeArr.add(no);
        }
        engineObj.add("non_question_patch_edits", nqeArr);
        root.add("engine_applied", engineObj);

        root.add("questions", questionsArr);

        Files.createDirectories(OUT_DIR);
        Gson gson = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
        Path outPath = OUT_DIR.resolve("questions.json");
        Files.writeString(outPath, gson.toJson(root) + "\n", StandardCharsets.UTF_8);

        System.out.printf("QuestionSplitter finished in %dms -> %s%n", System.currentTimeMillis() - t0, outPath);
        System.out.printf("  Patches=%d, Hunks=%d, AtomicChanges=%d, NonQuestionEdits=%d%n",
                patchFileCount, totalHunks, totalAtomicChanges, nonQuestionEdits.size());
        System.out.printf("  ModifiedOuterVanillaMethods=%d (CollapsedLambdasAndInners=%d) -> MergedQuestions=%d%n",
                nBase, totalCollapsed, nQuestions);
        System.out.printf("  Landing: replace=%d, conflict=%d | Side: client=%d, common=%d, mixed=%d%n",
                landingReplaceCount, landingConflictCount, clientOnlyQuestions, commonQuestions, mixedSideQuestions);
        System.out.printf("  Difficulty: %s%n", difficultyCounts);
        System.out.printf("  Method count distribution: %s%n", methodCountDist);
        System.out.printf("  Questions >8 methods: %d | Field-RW-only question count: %d (1-hop=%d)%n",
                over8Arr.size(), fieldRwOnlyQuestionCount, fieldRw1HopQuestionCount);
    }

    private static void inspectMethodTarget(
            BaseMethodData bmd, String owner, String name, String desc,
            Map<String, ClassNode> forgeNodes, Map<String, ClassNode> vanillaNodes,
            Set<String> addedClasses, Set<MethodId> addedMethods,
            Map<String, String> atByMemberKey, D17Info d17
    ) {
        if (owner.startsWith("net/minecraftforge/") || owner.startsWith("cpw/mods/")) {
            bmd.calledForgeMethods.add(owner + "#" + name + desc);
            if (d17.capabilityTokenClasses.contains(owner)) {
                bmd.d17Transforms.add("capability_token_subclass:" + owner);
            }
            return;
        }
        if (addedClasses.contains(owner)) {
            bmd.addedClassesReferenced.add(owner);
        }
        MethodId am = resolveAddedMethodTarget(owner, name, desc, forgeNodes, vanillaNodes, addedMethods);
        if (am != null) {
            bmd.addedMethodsCalled.add(am.key());
        }
        String atKey = owner + "#" + name + desc;
        if (atByMemberKey.containsKey(atKey)) {
            bmd.accessTransformersUsed.add(atByMemberKey.get(atKey));
        }
        MethodId targetId = new MethodId(owner, name, desc);
        if (d17.coremodsByMethod.containsKey(targetId) && !targetId.equals(bmd.id)) {
            for (String cm : d17.coremodsByMethod.get(targetId)) {
                bmd.d17Transforms.add("calls_coremod_target:" + cm + ":" + targetId.key());
            }
        }
    }

    private static Set<MethodId> collectCalledMethods(List<MethodNode> body) {
        Set<MethodId> out = new HashSet<>();
        if (body == null) return out;
        for (MethodNode mn : body) {
            if (mn.instructions == null) continue;
            for (AbstractInsnNode insn = mn.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                if (insn instanceof MethodInsnNode mi) {
                    out.add(new MethodId(mi.owner, mi.name, mi.desc));
                } else if (insn instanceof InvokeDynamicInsnNode indy && indy.bsmArgs != null) {
                    for (Object arg : indy.bsmArgs) {
                        if (arg instanceof Handle h) out.add(new MethodId(h.getOwner(), h.getName(), h.getDesc()));
                    }
                }
            }
        }
        return out;
    }

    private static void verifyDagNoCycles(List<TreeSet<Integer>> depGraph, String[] qIds) {
        int n = depGraph.size();
        int[] state = new int[n];
        Deque<Integer> path = new ArrayDeque<>();
        for (int i = 0; i < n; i++) {
            if (state[i] == 0) dfsCheckCycle(i, depGraph, state, path, qIds);
        }
    }

    private static void dfsCheckCycle(int u, List<TreeSet<Integer>> g, int[] state, Deque<Integer> path, String[] qIds) {
        state[u] = 1;
        path.addLast(u);
        for (int v : g.get(u)) {
            if (state[v] == 1) {
                List<String> cycle = new ArrayList<>();
                boolean active = false;
                for (int node : path) {
                    if (node == v) active = true;
                    if (active) cycle.add(qIds[node]);
                }
                cycle.add(qIds[v]);
                throw new IllegalStateException("Dependency cycle detected: " + String.join(" -> ", cycle));
            } else if (state[v] == 0) {
                dfsCheckCycle(v, g, state, path, qIds);
            }
        }
        path.removeLast();
        state[u] = 2;
    }

    private static void static_checkPartition(int nBase, Map<Integer, List<Integer>> compMembers) {
        Set<Integer> seen = new HashSet<>();
        int total = 0;
        for (List<Integer> list : compMembers.values()) {
            total += list.size();
            seen.addAll(list);
        }
        if (total != nBase || seen.size() != nBase) {
            throw new IllegalStateException("Union-Find partition mismatch: total=" + total + " seen=" + seen.size() + " expected=" + nBase);
        }
    }

    private static boolean invokesSuperInit(MethodNode mn, String superOwner) {
        if (mn.instructions == null) return false;
        for (AbstractInsnNode insn = mn.instructions.getFirst(); insn != null; insn = insn.getNext()) {
            if (insn instanceof MethodInsnNode mi && mi.getOpcode() == Opcodes.INVOKESPECIAL && "<init>".equals(mi.name)) {
                return superOwner.equals(mi.owner);
            }
        }
        return false;
    }

    private static boolean accessesField(MethodNode mn, String owner, String name, String desc) {
        if (mn == null || mn.instructions == null) return false;
        for (AbstractInsnNode insn = mn.instructions.getFirst(); insn != null; insn = insn.getNext()) {
            if (insn instanceof FieldInsnNode fi && fi.owner.equals(owner) && fi.name.equals(name) && fi.desc.equals(desc)) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasNewForgeOrAddedRefs(
            MethodNode vmn, MethodNode fmn,
            Map<String, ClassNode> forgeNodes, Map<String, ClassNode> vanillaNodes,
            Set<FieldId> addedFields, Set<MethodId> addedMethods
    ) {
        if (fmn == null || fmn.instructions == null) return false;
        Set<String> fRefs = collectForgeAndAddedRefs(fmn, forgeNodes, vanillaNodes, addedFields, addedMethods);
        if (fRefs.isEmpty()) return false;
        if (vmn != null) fRefs.removeAll(collectForgeAndAddedRefs(vmn, forgeNodes, vanillaNodes, addedFields, addedMethods));
        return !fRefs.isEmpty();
    }

    private static Set<String> collectForgeAndAddedRefs(
            MethodNode mn,
            Map<String, ClassNode> forgeNodes, Map<String, ClassNode> vanillaNodes,
            Set<FieldId> addedFields, Set<MethodId> addedMethods
    ) {
        Set<String> out = new HashSet<>();
        if (mn == null || mn.instructions == null) return out;
        for (AbstractInsnNode n = mn.instructions.getFirst(); n != null; n = n.getNext()) {
            if (n instanceof MethodInsnNode mi) {
                if (mi.owner.startsWith("net/minecraftforge/") || mi.owner.startsWith("cpw/mods/")) {
                    out.add("FM:" + mi.owner + "#" + mi.name + mi.desc);
                } else {
                    MethodId am = resolveAddedMethodTarget(mi.owner, mi.name, mi.desc, forgeNodes, vanillaNodes, addedMethods);
                    if (am != null) out.add("AM:" + am.key());
                }
            } else if (n instanceof FieldInsnNode fi) {
                if (fi.owner.startsWith("net/minecraftforge/") || fi.owner.startsWith("cpw/mods/")) {
                    out.add("FF:" + fi.owner + "." + fi.name + ":" + fi.desc);
                } else {
                    FieldId af = resolveAddedFieldTarget(fi.owner, fi.name, fi.desc, forgeNodes, addedFields);
                    if (af != null) out.add("AF:" + af.key());
                }
            } else if (n instanceof TypeInsnNode ti && ti.desc.startsWith("net/minecraftforge/")) {
                out.add("FT:" + ti.desc);
            } else if (n instanceof InvokeDynamicInsnNode indy && indy.bsmArgs != null) {
                for (Object arg : indy.bsmArgs) {
                    if (arg instanceof Handle h) {
                        if (h.getOwner().startsWith("net/minecraftforge/") || h.getOwner().startsWith("cpw/mods/")) {
                            out.add("FH:" + h.getOwner() + "#" + h.getName() + h.getDesc());
                        } else {
                            MethodId am = resolveAddedMethodTarget(h.getOwner(), h.getName(), h.getDesc(), forgeNodes, vanillaNodes, addedMethods);
                            if (am != null) out.add("AM:" + am.key());
                        }
                    }
                }
            }
        }
        return out;
    }

    private static boolean containsIdentifierCall(String line, String methodName) {
        int idx = line.indexOf(methodName + "(");
        while (idx >= 0) {
            boolean leftOk = idx == 0 || !Character.isJavaIdentifierPart(line.charAt(idx - 1));
            if (leftOk) return true;
            idx = line.indexOf(methodName + "(", idx + 1);
        }
        return false;
    }

    private static boolean containsToken(String line, String token) {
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

    private static String classifyNonQuestionCategory(
            List<String> family, List<String> effDel, List<String> effAdd, boolean hitNonVanillaMember,
            Set<String> addedClasses, Map<String, String> superChanges,
            Map<String, TreeSet<String>> addedInterfaces, Set<FieldId> addedFields, Set<MethodId> addedMethods
    ) {
        if (hitNonVanillaMember) return "added_method_or_class";
        List<String> all = new ArrayList<>(effAdd);
        all.addAll(effDel);
        for (String cls : family) {
            if (addedClasses.contains(cls)) {
                String simple = cls.contains("$") ? cls.substring(cls.lastIndexOf('$') + 1) : cls.substring(cls.lastIndexOf('/') + 1);
                for (String l : effAdd) if (containsToken(l, simple)) return "added_class";
            }
        }
        for (String cls : family) {
            for (MethodId am : addedMethods) {
                if (!am.cls().equals(cls)) continue;
                String tok = "<init>".equals(am.name())
                        ? (cls.contains("$") ? cls.substring(cls.lastIndexOf('$') + 1) : cls.substring(cls.lastIndexOf('/') + 1))
                        : am.name();
                for (String l : effAdd) if (l.contains(tok + "(")) return "added_method";
            }
            for (FieldId af : addedFields) {
                if (!af.cls().equals(cls)) continue;
                for (String l : effAdd) if (containsToken(l, af.name())) return "added_field";
            }
            if (superChanges.containsKey(cls)) {
                for (String l : all) if (isPureTypeHeaderLine(l) && l.contains("extends")) return "super_change";
            }
            if (addedInterfaces.containsKey(cls)) {
                for (String l : all) if (isPureTypeHeaderLine(l) && (l.contains("implements") || l.contains("extends"))) return "added_interface";
            }
        }
        return "access_or_header";
    }

    private static String summarizeFirstLine(List<String> effAdd, List<String> effDel) {
        for (String s : effAdd) {
            String t = s.trim();
            if (!t.isEmpty()) return t.length() > 90 ? t.substring(0, 90) : t;
        }
        for (String s : effDel) {
            String t = s.trim();
            if (!t.isEmpty()) return t.length() > 90 ? t.substring(0, 90) : t;
        }
        return "";
    }

    private static String topClassName(String cls) {
        int d = cls.indexOf('$');
        return d >= 0 ? cls.substring(0, d) : cls;
    }

    private static JsonArray toJsonArray(Collection<String> items) {
        JsonArray arr = new JsonArray();
        for (String s : items) arr.add(s);
        return arr;
    }
}
