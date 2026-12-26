import com.google.gson.*;
import org.objectweb.asm.*;
import org.objectweb.asm.commons.ClassRemapper;
import org.objectweb.asm.commons.Remapper;
import org.objectweb.asm.tree.*;
import org.objectweb.asm.tree.analysis.*;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.jar.*;
import java.util.regex.*;
import java.util.zip.*;

/**
 * Static overlap analyzer for tasks/01-pilot.md Part 1.
 *
 * 1. Builds exact Mojang/SRG <-> Obf <-> Intermediary bidirectional mappings.
 * 2. Extracts every vanilla method modified by Forge 47.4.32 from the 662 source patches
 *    aligned against LineNumberTables in forge-1.20.1-47.4.32-client.jar.
 * 3. Remaps vanilla SRG and Forge patched classes to Intermediary.
 * 4. Parses Fabric API 0.92.13+1.20.1 and Modrinth top 100 1.20.1 Fabric mods
 *    (recursively unpacking META-INF/jars, skipping duplicate Fabric API sub-jars).
 * 5. Simulates Mixin + MixinExtras injection point resolution and ASM frame/LVT analysis
 *    against both vanilla and Forge bytecode to classify each injection.
 */
public class PilotAnalyzer {

    static final Path ROOT = Paths.get("e:\\artynis-rotcennoc");
    static final Path CACHE = ROOT.resolve("pilot\\.cache");
    static final Path MOJANG_MAP = CACHE.resolve("forge-client\\libraries\\net\\minecraft\\client\\1.20.1-20230612.114412\\client-1.20.1-20230612.114412-mappings.txt");
    static final Path MCP_CONFIG_ZIP = CACHE.resolve("downloads\\mcp_config-1.20.1-20230612.114412.zip");
    static final Path INTERMEDIARY_JAR = CACHE.resolve("downloads\\intermediary-1.20.1-v2.jar");
    static final Path VANILLA_SRG_CLIENT_JAR = CACHE.resolve("forge-client\\libraries\\net\\minecraft\\client\\1.20.1-20230612.114412\\client-1.20.1-20230612.114412-srg.jar");
    static final Path VANILLA_SRG_SERVER_JAR = CACHE.resolve("forge-server\\libraries\\net\\minecraft\\server\\1.20.1-20230612.114412\\server-1.20.1-20230612.114412-srg.jar");
    static final Path FORGE_PATCHED_JAR = CACHE.resolve("forge-client\\libraries\\net\\minecraftforge\\forge\\1.20.1-47.4.32\\forge-1.20.1-47.4.32-client.jar");
    static final Path FORGE_USERDEV_JAR = CACHE.resolve("downloads\\forge-1.20.1-47.4.32-userdev.jar");
    static final Path MANIFEST_JSON = CACHE.resolve("modrinth_top100.json");
    static final Path OUT_CSV = ROOT.resolve("reports\\01-pilot\\overlap.csv");
    static final Path OUT_SUMMARY = CACHE.resolve("overlap_summary.json");

    static final String V_UNAFFECTED = "不受影响";
    static final String V_BROKEN = "注入点消失或局部变量变了";
    static final String V_OVERWRITE = "整个方法被覆写";
    static final String V_UNKNOWN = "判断不了";

    // ==================== MAPPING INDEX ====================

    static class MappingIndex {
        // Obf <-> Mojang class internal names
        Map<String, String> obfToMoj = new HashMap<>();
        Map<String, String> mojToObf = new HashMap<>();
        // Obf <-> Intermediary class internal names
        Map<String, String> obfToInter = new HashMap<>();
        Map<String, String> interToObf = new HashMap<>();
        // Mojang <-> Intermediary class internal names
        Map<String, String> mojToInter = new HashMap<>();
        Map<String, String> interToMoj = new HashMap<>();

        // Member maps keyed by obfClass
        // obfField -> srgField, obfField -> interField
        Map<String, Map<String, String>> obfFieldToSrg = new HashMap<>();
        Map<String, Map<String, String>> obfFieldToInter = new HashMap<>();
        // srgField (keyed by mojClass) -> interField
        Map<String, Map<String, String>> mojSrgFieldToInter = new HashMap<>();

        // Method maps keyed by obfClass: (obfName + obfDesc) -> srgName / interName
        Map<String, Map<String, String>> obfMethodToSrg = new HashMap<>();
        Map<String, Map<String, String>> obfMethodToInter = new HashMap<>();
        // Keyed by mojClass: (srgName + srgDesc) -> interName
        Map<String, Map<String, String>> mojSrgMethodToInter = new HashMap<>();
        // Reverse: keyed by interClass: (interName + interDesc) -> srgName
        Map<String, Map<String, String>> interMethodToSrg = new HashMap<>();

        // Class hierarchy in Mojang/SRG space (superName + interfaces)
        Map<String, List<String>> mojParents = new HashMap<>();
        // Class hierarchy in Intermediary space
        Map<String, List<String>> interParents = new HashMap<>();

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
                    String line = br.readLine(); // header: tsrg2 obf srg id
                    String curObfClass = null;
                    while ((line = br.readLine()) != null) {
                        if (line.isEmpty()) continue;
                        if (!line.startsWith("\t")) {
                            String[] parts = line.split(" ");
                            curObfClass = parts[0];
                        } else if (!line.startsWith("\t\t") && curObfClass != null) {
                            String[] parts = line.substring(1).split(" ");
                            if (parts.length == 3) {
                                // field: obf srg id
                                obfFieldToSrg.computeIfAbsent(curObfClass, k -> new HashMap<>()).put(parts[0], parts[1]);
                            } else if (parts.length == 4 && parts[1].startsWith("(")) {
                                // method: obf desc srg id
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
                    String line = br.readLine(); // tiny 2 0 official intermediary
                    String curObfClass = null;
                    while ((line = br.readLine()) != null) {
                        if (line.isEmpty()) continue;
                        if (line.startsWith("c\t")) {
                            String[] parts = line.split("\t");
                            curObfClass = parts[1];
                            String inter = parts[2];
                            obfToInter.put(curObfClass, inter);
                            interToObf.put(inter, curObfClass);
                        } else if (line.startsWith("\tf\t") && curObfClass != null) {
                            String[] parts = line.split("\t");
                            // \t f \t obfDesc \t obfName \t interName
                            obfFieldToInter.computeIfAbsent(curObfClass, k -> new HashMap<>()).put(parts[3], parts[4]);
                        } else if (line.startsWith("\tm\t") && curObfClass != null) {
                            String[] parts = line.split("\t");
                            // \t m \t obfDesc \t obfName \t interName
                            obfMethodToInter.computeIfAbsent(curObfClass, k -> new HashMap<>()).put(parts[3] + parts[2], parts[4]);
                        }
                    }
                }
            }
        }

        private void buildBridge() {
            for (Map.Entry<String, String> e : obfToMoj.entrySet()) {
                String obf = e.getKey();
                String moj = e.getValue();
                String inter = obfToInter.get(obf);
                if (inter != null) {
                    mojToInter.put(moj, inter);
                    interToMoj.put(inter, moj);
                }
            }
            // Bridge fields
            for (Map.Entry<String, Map<String, String>> ce : obfFieldToInter.entrySet()) {
                String obfClass = ce.getKey();
                String mojClass = obfToMoj.getOrDefault(obfClass, obfClass);
                Map<String, String> srgFields = obfFieldToSrg.getOrDefault(obfClass, Collections.emptyMap());
                Map<String, String> target = mojSrgFieldToInter.computeIfAbsent(mojClass, k -> new HashMap<>());
                for (Map.Entry<String, String> fe : ce.getValue().entrySet()) {
                    String obfName = fe.getKey();
                    String interName = fe.getValue();
                    String srgName = srgFields.getOrDefault(obfName, obfName);
                    target.put(srgName, interName);
                }
            }
            // Bridge methods
            Remapper obfToMojRemapper = new Remapper() {
                @Override
                public String map(String internalName) {
                    return obfToMoj.getOrDefault(internalName, internalName);
                }
            };
            Remapper obfToInterRemapper = new Remapper() {
                @Override
                public String map(String internalName) {
                    return obfToInter.getOrDefault(internalName, internalName);
                }
            };
            for (Map.Entry<String, Map<String, String>> ce : obfMethodToInter.entrySet()) {
                String obfClass = ce.getKey();
                String mojClass = obfToMoj.getOrDefault(obfClass, obfClass);
                String interClass = obfToInter.getOrDefault(obfClass, obfClass);
                Map<String, String> srgMethods = obfMethodToSrg.getOrDefault(obfClass, Collections.emptyMap());
                Map<String, String> target = mojSrgMethodToInter.computeIfAbsent(mojClass, k -> new HashMap<>());
                Map<String, String> rev = interMethodToSrg.computeIfAbsent(interClass, k -> new HashMap<>());
                for (Map.Entry<String, String> me : ce.getValue().entrySet()) {
                    String obfKey = me.getKey();
                    int paren = obfKey.indexOf('(');
                    String obfName = obfKey.substring(0, paren);
                    String obfDesc = obfKey.substring(paren);
                    String interName = me.getValue();
                    String srgName = srgMethods.getOrDefault(obfKey, obfName);
                    String mojDesc = obfToMojRemapper.mapMethodDesc(obfDesc);
                    String interDesc = obfToInterRemapper.mapMethodDesc(obfDesc);
                    target.put(srgName + mojDesc, interName);
                    rev.put(interName + interDesc, srgName);
                }
            }
        }

        void loadHierarchyFromJar(Path jarPath) throws IOException {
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

                        String interName = mojToInter.getOrDefault(name, name);
                        List<String> ip = new ArrayList<>();
                        for (String p : parents) ip.add(mojToInter.getOrDefault(p, p));
                        interParents.putIfAbsent(interName, ip);
                    }
                }
            }
        }

        String resolveSrgMethodToInter(String mojOwner, String srgName, String mojDesc) {
            if (srgName.equals("<init>") || srgName.equals("<clinit>")) return srgName;
            String key = srgName + mojDesc;
            Deque<String> q = new ArrayDeque<>();
            Set<String> seen = new HashSet<>();
            q.add(mojOwner);
            while (!q.isEmpty()) {
                String cur = q.poll();
                if (!seen.add(cur)) continue;
                Map<String, String> m = mojSrgMethodToInter.get(cur);
                if (m != null) {
                    String mapped = m.get(key);
                    if (mapped != null) return mapped;
                }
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
                if (m != null) {
                    String mapped = m.get(srgName);
                    if (mapped != null) return mapped;
                }
                List<String> ps = mojParents.get(cur);
                if (ps != null) q.addAll(ps);
            }
            return srgName;
        }

        String resolveInterMethodToSrg(String interOwner, String interName, String interDesc) {
            if (interName.equals("<init>") || interName.equals("<clinit>")) return interName;
            String key = interName + interDesc;
            Deque<String> q = new ArrayDeque<>();
            Set<String> seen = new HashSet<>();
            q.add(interOwner);
            while (!q.isEmpty()) {
                String cur = q.poll();
                if (!seen.add(cur)) continue;
                Map<String, String> m = interMethodToSrg.get(cur);
                if (m != null) {
                    String mapped = m.get(key);
                    if (mapped != null) return mapped;
                }
                List<String> ps = interParents.get(cur);
                if (ps != null) q.addAll(ps);
            }
            return interName;
        }

        Remapper createSrgToInterRemapper() {
            return new Remapper() {
                @Override
                public String map(String internalName) {
                    return mojToInter.getOrDefault(internalName, internalName);
                }

                @Override
                public String mapMethodName(String owner, String name, String descriptor) {
                    return resolveSrgMethodToInter(owner, name, descriptor);
                }

                @Override
                public String mapFieldName(String owner, String name, String descriptor) {
                    return resolveSrgFieldToInter(owner, name);
                }
            };
        }
    }

    // ==================== JAR LOADING ====================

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
        ClassRemapper cr = new ClassRemapper(cn, remapper);
        new ClassReader(bytes).accept(cr, 0);
        return cn;
    }

    // ==================== PART 1A: EXTRACT FORGE MODIFIED VANILLA METHODS ====================

    static class MethodId {
        final String interOwner;
        final String interName;
        final String interDesc;
        final String mojOwner;
        final String srgName;
        final String mojDesc;

        MethodId(String interOwner, String interName, String interDesc, String mojOwner, String srgName, String mojDesc) {
            this.interOwner = interOwner;
            this.interName = interName;
            this.interDesc = interDesc;
            this.mojOwner = mojOwner;
            this.srgName = srgName;
            this.mojDesc = mojDesc;
        }

        String interKey() {
            return interOwner + "#" + interName + interDesc;
        }

        String displayClass() {
            return mojOwner + " (" + interOwner + ")";
        }

        String displayMethod() {
            return srgName + " / " + interName + interDesc;
        }
    }

    static class MethodSpan {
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

        int spanSize() {
            return maxLine - minLine;
        }
    }

    static final Pattern HUNK_HEADER = Pattern.compile("^@@ -(\\d+)(?:,(\\d+))? \\+[\\d_]+(?:,(\\d+))? @@.*");

    static class PatchExtractionResult {
        int patchFiles = 0;
        int totalHunks = 0;
        int addOnlyHunks = 0;
        int hunksMatchedToMethod = 0;
        int hunksHeaderOrFieldOrAddedOnly = 0;
        Map<String, MethodId> modifiedVanillaMethods = new LinkedHashMap<>();
        int addedForgeMethods = 0;
        int modifiedLambdasOrSynthetics = 0;
        int modifiedConstructors = 0;
        int modifiedClinit = 0;
        int modifiedNormalMethods = 0;
        Set<String> classHeaderModifiedClasses = new LinkedHashSet<>();
    }

    static PatchExtractionResult extractModifiedMethods(
            MappingIndex mappings,
            Remapper srgToInter,
            Map<String, byte[]> vanillaBytes,
            Map<String, byte[]> forgeBytes
    ) throws IOException {
        PatchExtractionResult res = new PatchExtractionResult();

        // Group forge classes by top-level class name (before '$')
        Map<String, List<String>> forgeByTop = new HashMap<>();
        for (String cls : forgeBytes.keySet()) {
            int dollar = cls.indexOf('$');
            String top = dollar >= 0 ? cls.substring(0, dollar) : cls;
            forgeByTop.computeIfAbsent(top, k -> new ArrayList<>()).add(cls);
        }

        try (ZipFile zf = new ZipFile(FORGE_USERDEV_JAR.toFile())) {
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
                res.patchFiles++;
                // Entry path: patches/net/minecraft/.../Foo.java.patch
                String rel = ze.getName().substring("patches/".length());
                String topClass = rel.substring(0, rel.length() - ".java.patch".length());

                String text;
                try (InputStream is = zf.getInputStream(ze)) {
                    text = new String(is.readAllBytes(), StandardCharsets.UTF_8);
                }

                // Gather all MethodSpans across topClass and its nested classes in forgeBytes
                List<String> family = forgeByTop.getOrDefault(topClass, Collections.emptyList());
                List<MethodSpan> forgeSpans = new ArrayList<>();
                Map<String, ClassNode> vanillaNodes = new HashMap<>();
                Map<String, ClassNode> forgeNodes = new HashMap<>();

                for (String cls : family) {
                    ClassNode fcn = readClassNode(forgeBytes.get(cls));
                    forgeNodes.put(cls, fcn);
                    byte[] vb = vanillaBytes.get(cls);
                    ClassNode vcn = vb != null ? readClassNode(vb) : null;
                    if (vcn != null) vanillaNodes.put(cls, vcn);

                    // Check superName / interfaces change
                    if (vcn != null) {
                        if (!Objects.equals(vcn.superName, fcn.superName) || !new HashSet<>(vcn.interfaces).equals(new HashSet<>(fcn.interfaces))) {
                            res.classHeaderModifiedClasses.add(cls);
                        }
                    }

                    for (MethodNode mn : fcn.methods) {
                        Set<Integer> lineSet = new HashSet<>();
                        int minL = Integer.MAX_VALUE;
                        int maxL = Integer.MIN_VALUE;
                        for (AbstractInsnNode insn = mn.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                            if (insn instanceof LineNumberNode lnn) {
                                lineSet.add(lnn.line);
                                if (lnn.line < minL) minL = lnn.line;
                                if (lnn.line > maxL) maxL = lnn.line;
                            }
                        }
                        if (!lineSet.isEmpty()) {
                            forgeSpans.add(new MethodSpan(cls, mn, minL, maxL, lineSet));
                        }
                    }
                }

                // Parse hunks and track accurate new-file line numbers
                int delta = 0;
                String[] lines = text.split("\r?\n", -1);
                int idx = 0;
                Set<String> touchedForgeMethods = new LinkedHashSet<>();

                while (idx < lines.length) {
                    Matcher m = HUNK_HEADER.matcher(lines[idx]);
                    if (!m.matches()) {
                        idx++;
                        continue;
                    }
                    res.totalHunks++;
                    int oldStart = Integer.parseInt(m.group(1));
                    int oldCount = m.group(2) != null ? Integer.parseInt(m.group(2)) : 1;
                    int newCount = m.group(3) != null ? Integer.parseInt(m.group(3)) : 1;
                    int curNew = oldStart + delta;
                    boolean hasAdd = false;
                    boolean hasDel = false;
                    Set<Integer> changedNewLines = new LinkedHashSet<>();
                    List<String> hunkChangedTexts = new ArrayList<>();
                    idx++;
                    while (idx < lines.length && !lines[idx].startsWith("@@ ") && !lines[idx].startsWith("--- ")) {
                        String l = lines[idx];
                        if (l.startsWith("+")) {
                            hasAdd = true;
                            changedNewLines.add(curNew);
                            hunkChangedTexts.add(l);
                            curNew++;
                        } else if (l.startsWith("-")) {
                            hasDel = true;
                            // Anchor deletion at curNew and curNew - 1 (for deletions at end of block)
                            changedNewLines.add(curNew);
                            if (curNew > 1) changedNewLines.add(curNew - 1);
                            hunkChangedTexts.add(l);
                        } else if (l.startsWith(" ")) {
                            curNew++;
                        } else if (l.startsWith("\\")) {
                            // "\ No newline at end of file"
                        } else if (l.isEmpty() && idx == lines.length - 1) {
                            break;
                        } else {
                            // Empty context line if stripped
                            curNew++;
                        }
                        idx++;
                    }
                    delta += (newCount - oldCount);
                    if (hasAdd && !hasDel) res.addOnlyHunks++;

                    // Map changedNewLines to smallest enclosing MethodSpan
                    boolean hunkMatchedAny = false;
                    for (int ln : changedNewLines) {
                        // Prefer exact line match, else smallest span covering ln
                        List<MethodSpan> exact = new ArrayList<>();
                        List<MethodSpan> covering = new ArrayList<>();
                        for (MethodSpan sp : forgeSpans) {
                            if (sp.lines.contains(ln)) exact.add(sp);
                            else if (ln >= sp.minLine && ln <= sp.maxLine) covering.add(sp);
                        }
                        List<MethodSpan> chosen = !exact.isEmpty() ? exact : covering;
                        if (!chosen.isEmpty()) {
                            // Pick smallest span (so inner/lambda method gets inner lines, not outer method)
                            chosen.sort(Comparator.comparingInt(MethodSpan::spanSize));
                            int bestSpan = chosen.get(0).spanSize();
                            for (MethodSpan sp : chosen) {
                                // Include ties (e.g. multiple constructors sharing field initializer line)
                                if (sp.spanSize() <= bestSpan || sp.mn.name.equals("<init>") || sp.mn.name.equals("<clinit>")) {
                                    if (sp.lines.contains(ln) || sp.spanSize() == bestSpan) {
                                        touchedForgeMethods.add(sp.mojClass + "#" + sp.mn.name + sp.mn.desc);
                                        hunkMatchedAny = true;
                                    }
                                }
                            }
                        }
                    }
                    // Also check if hunk changes a method's signature/declaration line just above minLine (e.g., 1-2 lines before minLine)
                    if (!hunkMatchedAny) {
                        for (int ln : changedNewLines) {
                            for (MethodSpan sp : forgeSpans) {
                                if (ln >= sp.minLine - 2 && ln < sp.minLine) {
                                    // Verify one of the changed lines looks like method declaration (has '(' and ')')
                                    for (String ct : hunkChangedTexts) {
                                        if (ct.contains("(") && ct.contains(")") && !ct.contains("class ") && !ct.contains("import ")) {
                                            touchedForgeMethods.add(sp.mojClass + "#" + sp.mn.name + sp.mn.desc);
                                            hunkMatchedAny = true;
                                        }
                                    }
                                }
                            }
                        }
                    }
                    if (hunkMatchedAny) res.hunksMatchedToMethod++;
                    else res.hunksHeaderOrFieldOrAddedOnly++;
                }

                // Also check for any vanilla method whose super-constructor call or descriptor/body changed due to class header change
                for (String cls : family) {
                    ClassNode vcn = vanillaNodes.get(cls);
                    ClassNode fcn = forgeNodes.get(cls);
                    if (vcn == null || fcn == null) continue;
                    // Build lookup of vanilla methods
                    Map<String, MethodNode> vMethods = new HashMap<>();
                    for (MethodNode vmn : vcn.methods) {
                        vMethods.put(vmn.name + vmn.desc, vmn);
                    }
                    // If class superName changed (e.g. ItemStack extends CapabilityProvider), all constructors are modified
                    if (!Objects.equals(vcn.superName, fcn.superName)) {
                        for (MethodNode fmn : fcn.methods) {
                            if (fmn.name.equals("<init>") && vMethods.containsKey(fmn.name + fmn.desc)) {
                                touchedForgeMethods.add(cls + "#" + fmn.name + fmn.desc);
                            }
                        }
                    }
                    for (MethodNode fmn : fcn.methods) {
                        String sig = fmn.name + fmn.desc;
                        String fullKey = cls + "#" + sig;
                        if (!touchedForgeMethods.contains(fullKey)) continue;
                        if (!vMethods.containsKey(sig)) {
                            // Forge-added method (e.g. new overload / helper)
                            res.addedForgeMethods++;
                            continue;
                        }
                        String interOwner = srgToInter.map(cls);
                        String interName = srgToInter.mapMethodName(cls, fmn.name, fmn.desc);
                        String interDesc = srgToInter.mapMethodDesc(fmn.desc);
                        MethodId mid = new MethodId(interOwner, interName, interDesc, cls, fmn.name, fmn.desc);
                        if (res.modifiedVanillaMethods.putIfAbsent(mid.interKey(), mid) == null) {
                            if (fmn.name.equals("<init>")) res.modifiedConstructors++;
                            else if (fmn.name.equals("<clinit>")) res.modifiedClinit++;
                            else if ((fmn.access & Opcodes.ACC_SYNTHETIC) != 0 || fmn.name.startsWith("lambda$")) res.modifiedLambdasOrSynthetics++;
                            else res.modifiedNormalMethods++;
                        }
                    }
                }
            }
        }
        return res;
    }

    // ==================== PART 1B: MIXIN PARSING & INJECTION SIMULATION ====================

    static class Refmap {
        Map<String, Map<String, String>> mappings = new HashMap<>();

        static Refmap parse(String jsonText) {
            Refmap r = new Refmap();
            try {
                JsonObject root = JsonParser.parseString(jsonText).getAsJsonObject();
                // Load "mappings" first, then overlay "data.named:intermediary" if present
                if (root.has("mappings") && root.get("mappings").isJsonObject()) {
                    loadSection(r, root.getAsJsonObject("mappings"));
                }
                if (root.has("data") && root.get("data").isJsonObject()) {
                    JsonObject data = root.getAsJsonObject("data");
                    if (data.has("named:intermediary") && data.get("named:intermediary").isJsonObject()) {
                        loadSection(r, data.getAsJsonObject("named:intermediary"));
                    }
                }
            } catch (Exception ignored) {
            }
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
            // Also try dotted class name
            String dotted = mixinClass.replace('/', '.');
            m = mappings.get(dotted);
            if (m != null && m.containsKey(raw)) return m.get(raw);
            return raw;
        }
    }

    static class AtSpec {
        String value; // HEAD, TAIL, RETURN, INVOKE, INVOKE_ASSIGN, FIELD, NEW, CONSTANT, JUMP, OPCODE, etc.
        String target; // raw or remapped
        int ordinal = -1;
        int opcode = -1;
        String shift = "NONE";
        List<String> args = new ArrayList<>();
        String sliceId = "";
    }

    static class SliceSpec {
        String id = "";
        AtSpec from;
        AtSpec to;
    }

    static class ConstantSpec {
        boolean hasInt, hasFloat, hasLong, hasDouble, hasString, hasClass, hasNull;
        int intVal;
        float floatVal;
        long longVal;
        double doubleVal;
        String stringVal;
        String classVal;
        int ordinal = -1;
        List<String> expandZeroConditions = new ArrayList<>();
        String sliceId = "";
    }

    static class OverlapRow {
        String classDisplay;
        String methodDisplay;
        String methodKey;
        String modSlug;
        boolean isRenderMod;
        String annotationType;
        String injectionPoint;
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
        if (rawTarget != null) {
            spec.target = doRemap ? refmap.remap(mixinClass, rawTarget) : rawTarget;
        }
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
                if (doRemap && s.startsWith("class=")) {
                    String cv = s.substring(6);
                    String mapped = refmap.remap(mixinClass, cv);
                    spec.args.add("class=" + mapped);
                } else {
                    spec.args.add(s);
                }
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

    static ConstantSpec parseConstant(AnnotationNode an, Refmap refmap, String mixinClass, boolean remap) {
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
            for (Object o : list) {
                if (o instanceof String[] arr && arr.length == 2) cs.expandZeroConditions.add(arr[1]);
            }
        }
        String sid = (String) getAnnValue(an, "slice");
        if (sid != null) cs.sliceId = sid;
        return cs;
    }

    static class TargetMember {
        String owner; // null if omitted
        String name;
        String desc;  // null if omitted
        boolean isField;
    }

    static TargetMember parseTargetSelector(String s) {
        if (s == null || s.isEmpty()) return null;
        s = s.trim().replaceAll("\\s*:\\s*", ":");
        TargetMember tm = new TargetMember();
        // Formats:
        // Lowner;name(args)ret
        // Lowner;name:fieldDesc
        // owner.name(args)ret
        // name(args)ret
        // Lowner; -> NEW target
        if (s.startsWith("L") && s.contains(";")) {
            int semi = s.indexOf(';');
            tm.owner = s.substring(1, semi).replace('.', '/');
            String rest = s.substring(semi + 1);
            if (rest.isEmpty()) {
                return tm;
            }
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
            if (dot >= 0) {
                tm.owner = left.substring(0, dot).replace('.', '/');
                tm.name = left.substring(dot + 1);
            } else {
                tm.name = left;
            }
            return tm;
        }
        if (colon >= 0) {
            String left = s.substring(0, colon);
            tm.desc = s.substring(colon + 1);
            tm.isField = true;
            int dot = left.lastIndexOf('.');
            if (dot >= 0) {
                tm.owner = left.substring(0, dot).replace('.', '/');
                tm.name = left.substring(dot + 1);
            } else {
                tm.name = left;
            }
            return tm;
        }
        // Plain class or method name
        tm.name = s;
        return tm;
    }

    static List<Integer> findAtMatches(MethodNode mn, AtSpec at, int startIdx, int endIdx) {
        List<Integer> matches = new ArrayList<>();
        if (at == null || at.value == null) return matches;
        String kind = at.value;
        // Strip MixinExtras prefix if any (e.g. MIXINEXTRAS:EXPRESSION)
        int n = mn.instructions.size();
        int lo = Math.max(0, startIdx);
        int hi = Math.min(n - 1, endIdx);

        if ("HEAD".equals(kind)) {
            for (int i = lo; i <= hi; i++) {
                AbstractInsnNode insn = mn.instructions.get(i);
                if (insn.getOpcode() >= 0) {
                    matches.add(i);
                    break;
                }
            }
            return matches;
        }
        if ("TAIL".equals(kind)) {
            for (int i = hi; i >= lo; i--) {
                int op = mn.instructions.get(i).getOpcode();
                if (op >= Opcodes.IRETURN && op <= Opcodes.RETURN) {
                    matches.add(i);
                    break;
                }
            }
            return matches;
        }
        if ("RETURN".equals(kind)) {
            for (int i = lo; i <= hi; i++) {
                int op = mn.instructions.get(i).getOpcode();
                if (op >= Opcodes.IRETURN && op <= Opcodes.RETURN) {
                    matches.add(i);
                }
            }
            return matches;
        }
        if ("INVOKE".equals(kind) || "INVOKE_ASSIGN".equals(kind) || "INVOKE_STRING".equals(kind)) {
            TargetMember tm = parseTargetSelector(at.target);
            if (tm == null || tm.name == null) return null; // unparseable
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
                    // Format: (args)Lowner; or Lowner;<init>(args)V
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
                if (insn instanceof TypeInsnNode tin && tin.getOpcode() == Opcodes.NEW) {
                    if (!targetClass.equals(tin.desc)) continue;
                    if (ctorDesc != null) {
                        // Look forward for matching INVOKESPECIAL <init>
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
            }
            return findConstantMatches(mn, cs, lo, hi);
        }
        if ("JUMP".equals(kind)) {
            for (int i = lo; i <= hi; i++) {
                AbstractInsnNode insn = mn.instructions.get(i);
                if (insn instanceof JumpInsnNode) {
                    if (at.opcode >= 0 && insn.getOpcode() != at.opcode) continue;
                    matches.add(i);
                }
            }
            return matches;
        }
        if ("STORE".equals(kind) || "LOAD".equals(kind)) {
            boolean isStore = "STORE".equals(kind);
            for (int i = lo; i <= hi; i++) {
                AbstractInsnNode insn = mn.instructions.get(i);
                int op = insn.getOpcode();
                if (at.opcode >= 0) {
                    if (op == at.opcode) matches.add(i);
                } else if (isStore && op >= Opcodes.ISTORE && op <= Opcodes.ASTORE) {
                    matches.add(i);
                } else if (!isStore && op >= Opcodes.ILOAD && op <= Opcodes.ALOAD) {
                    matches.add(i);
                }
            }
            return matches;
        }
        if ("MIXINEXTRAS:EXPRESSION".equals(kind) || kind.contains("EXPRESSION") || "CUSTOM".equals(kind)) {
            return null; // Cannot statically evaluate MixinExtras @Expression / custom injection points
        }
        if ("INSTANCEOF".equals(kind) || "CHECKCAST".equals(kind)) {
            int expectedOp = "INSTANCEOF".equals(kind) ? Opcodes.INSTANCEOF : Opcodes.CHECKCAST;
            String t = at.target;
            if (t != null) {
                t = t.trim().replace('.', '/');
                if (t.startsWith("L") && t.endsWith(";")) t = t.substring(1, t.length() - 1);
            }
            for (int i = lo; i <= hi; i++) {
                AbstractInsnNode insn = mn.instructions.get(i);
                if (insn instanceof TypeInsnNode tin && tin.getOpcode() == expectedOp) {
                    if (t == null || t.isEmpty() || t.equals(tin.desc)) matches.add(i);
                }
            }
            return matches;
        }
        // Fallback: if opcode is explicitly given
        if (at.opcode >= 0) {
            for (int i = lo; i <= hi; i++) {
                if (mn.instructions.get(i).getOpcode() == at.opcode) matches.add(i);
            }
            return matches;
        }
        return null;
    }

    static List<Integer> findConstantMatches(MethodNode mn, ConstantSpec cs, int lo, int hi) {
        List<Integer> matches = new ArrayList<>();
        boolean anySpec = cs.hasInt || cs.hasFloat || cs.hasLong || cs.hasDouble || cs.hasString || cs.hasClass || cs.hasNull;
        if (!anySpec) return null;
        for (int i = lo; i <= hi; i++) {
            AbstractInsnNode insn = mn.instructions.get(i);
            int op = insn.getOpcode();
            if (cs.hasNull && op == Opcodes.ACONST_NULL) { matches.add(i); continue; }
            if (cs.hasInt) {
                Integer val = getIntConst(insn);
                if (val != null && val == cs.intVal) { matches.add(i); continue; }
                if (cs.intVal == 0 && !cs.expandZeroConditions.isEmpty() && insn instanceof JumpInsnNode) {
                    if (op == Opcodes.IFEQ || op == Opcodes.IFNE || op == Opcodes.IFLT || op == Opcodes.IFGE || op == Opcodes.IFGT || op == Opcodes.IFLE) {
                        matches.add(i);
                        continue;
                    }
                }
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
            if (cs.hasString && insn instanceof LdcInsnNode ldc && cs.stringVal.equals(ldc.cst)) {
                matches.add(i); continue;
            }
            if (cs.hasClass && insn instanceof LdcInsnNode ldc && ldc.cst instanceof Type t && cs.classVal.equals(t.getInternalName())) {
                matches.add(i);
            }
        }
        return matches;
    }

    static Integer getIntConst(AbstractInsnNode insn) {
        int op = insn.getOpcode();
        if (op >= Opcodes.ICONST_M1 && op <= Opcodes.ICONST_5) return op - Opcodes.ICONST_0;
        if (insn instanceof IntInsnNode iin && (op == Opcodes.BIPUSH || op == Opcodes.SIPUSH)) return iin.operand;
        if (insn instanceof LdcInsnNode ldc && ldc.cst instanceof Integer iv) return iv;
        return null;
    }

    static Float getFloatConst(AbstractInsnNode insn) {
        int op = insn.getOpcode();
        if (op == Opcodes.FCONST_0) return 0f;
        if (op == Opcodes.FCONST_1) return 1f;
        if (op == Opcodes.FCONST_2) return 2f;
        if (insn instanceof LdcInsnNode ldc && ldc.cst instanceof Float fv) return fv;
        return null;
    }

    static Long getLongConst(AbstractInsnNode insn) {
        int op = insn.getOpcode();
        if (op == Opcodes.LCONST_0) return 0L;
        if (op == Opcodes.LCONST_1) return 1L;
        if (insn instanceof LdcInsnNode ldc && ldc.cst instanceof Long lv) return lv;
        return null;
    }

    static Double getDoubleConst(AbstractInsnNode insn) {
        int op = insn.getOpcode();
        if (op == Opcodes.DCONST_0) return 0.0;
        if (op == Opcodes.DCONST_1) return 1.0;
        if (insn instanceof LdcInsnNode ldc && ldc.cst instanceof Double dv) return dv;
        return null;
    }

    static int[] resolveSliceRange(MethodNode mn, SliceSpec slice) {
        int start = 0;
        int end = mn.instructions.size() - 1;
        if (slice == null) return new int[]{start, end};
        if (slice.from != null) {
            List<Integer> fm = findAtMatches(mn, slice.from, 0, end);
            if (fm == null) return null; // unparseable
            if (fm.isEmpty()) return new int[]{-1, -1}; // disappeared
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

    // Exact type-tracking ASM interpreter (preserves exact class types instead of collapsing to Object)
    static class ExactTypeInterpreter extends BasicInterpreter {
        private final Map<String, List<String>> parentsMap;

        ExactTypeInterpreter(Map<String, List<String>> parentsMap) {
            super(Opcodes.ASM9);
            this.parentsMap = parentsMap;
        }

        @Override
        public BasicValue newValue(Type type) {
            if (type == null) return BasicValue.UNINITIALIZED_VALUE;
            if (type.getSort() == Type.VOID) return null;
            if (type.getSort() == Type.OBJECT || type.getSort() == Type.ARRAY) {
                return new BasicValue(type);
            }
            return super.newValue(type);
        }

        @Override
        public BasicValue newOperation(AbstractInsnNode insn) throws AnalyzerException {
            if (insn.getOpcode() == Opcodes.NEW) {
                return newValue(Type.getObjectType(((TypeInsnNode) insn).desc));
            }
            if (insn.getOpcode() == Opcodes.ACONST_NULL) {
                return new BasicValue(Type.getObjectType("null"));
            }
            if (insn.getOpcode() == Opcodes.LDC) {
                Object cst = ((LdcInsnNode) insn).cst;
                if (cst instanceof String) return newValue(Type.getObjectType("java/lang/String"));
                if (cst instanceof Type) return newValue(Type.getObjectType("java/lang/Class"));
            }
            return super.newOperation(insn);
        }

        @Override
        public BasicValue unaryOperation(AbstractInsnNode insn, BasicValue value) throws AnalyzerException {
            if (insn.getOpcode() == Opcodes.CHECKCAST) {
                return newValue(Type.getObjectType(((TypeInsnNode) insn).desc));
            }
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
            Type t1 = v1.getType();
            Type t2 = v2.getType();
            if (t1 != null && t2 != null) {
                if ("null".equals(t1.getInternalName()) && (t2.getSort() == Type.OBJECT || t2.getSort() == Type.ARRAY)) return v2;
                if ("null".equals(t2.getInternalName()) && (t1.getSort() == Type.OBJECT || t1.getSort() == Type.ARRAY)) return v1;
                if (t1.getSort() == Type.OBJECT && t2.getSort() == Type.OBJECT) {
                    String common = findCommonSuper(t1.getInternalName(), t2.getInternalName());
                    return new BasicValue(Type.getObjectType(common));
                }
                if ((t1.getSort() == Type.OBJECT || t1.getSort() == Type.ARRAY)
                        && (t2.getSort() == Type.OBJECT || t2.getSort() == Type.ARRAY)) {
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

    // Analyze JVM local variable frame types at instruction index using exact type tracking
    static Frame<BasicValue>[] analyzeFrames(String owner, MethodNode mn) {
        try {
            Analyzer<BasicValue> analyzer = new Analyzer<>(new ExactTypeInterpreter(INTER_PARENTS_GLOBAL));
            return analyzer.analyze(owner, mn);
        } catch (Exception e) {
            return null;
        }
    }

    static List<String> getLocalTypesAt(Frame<BasicValue>[] frames, int insnIdx, int firstLocalSlot) {
        if (frames == null || insnIdx < 0 || insnIdx >= frames.length || frames[insnIdx] == null) return null;
        Frame<BasicValue> f = frames[insnIdx];
        List<String> out = new ArrayList<>();
        for (int s = firstLocalSlot; s < f.getLocals(); s++) {
            BasicValue v = f.getLocal(s);
            if (v == null || v == BasicValue.UNINITIALIZED_VALUE) {
                out.add("TOP");
            } else if (v.getType() != null) {
                out.add(v.getType().getDescriptor());
                if (v.getSize() == 2) s++;
            } else {
                out.add("REF");
            }
        }
        return out;
    }

    static int firstNonParamSlot(MethodNode mn) {
        int slot = ((mn.access & Opcodes.ACC_STATIC) != 0) ? 0 : 1;
        for (Type arg : Type.getArgumentTypes(mn.desc)) slot += arg.getSize();
        return slot;
    }

    static String[] evaluateInjection(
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
            return new String[]{V_OVERWRITE, "Method overwritten by mixin"};
        }
        if ("@WrapMethod".equals(annType)) {
            return new String[]{V_UNAFFECTED, "Wraps entire method signature (unchanged)"};
        }

        Boolean annRemap = (Boolean) getAnnValue(ann, "remap");
        boolean remap = annRemap != null ? annRemap : defaultRemap;

        // Parse slices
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

        // Check for MixinExtras @Local parameter annotations on handler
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

        // Check LocalCapture on @Inject
        boolean capturesLocals = false;
        String localsMode = "NO_CAPTURE";
        if ("@Inject".equals(annType)) {
            Object locObj = getAnnValue(ann, "locals");
            if (locObj instanceof String[] arr && arr.length == 2) {
                localsMode = arr[1];
                if (!"NO_CAPTURE".equals(localsMode)) capturesLocals = true;
            }
        }

        // Handle @ModifyConstant
        if ("@ModifyConstant".equals(annType)) {
            List<ConstantSpec> cspecs = new ArrayList<>();
            Object cObj = getAnnValue(ann, "constant");
            if (cObj instanceof AnnotationNode can) cspecs.add(parseConstant(can, refmap, mixinClass, remap));
            else if (cObj instanceof List<?> list) {
                for (Object o : list) if (o instanceof AnnotationNode can) cspecs.add(parseConstant(can, refmap, mixinClass, remap));
            }
            if (cspecs.isEmpty()) return new String[]{V_UNKNOWN, "No @Constant specified"};
            for (ConstantSpec cs : cspecs) {
                SliceSpec sp = slices.get(cs.sliceId);
                int[] vr = resolveSliceRange(vanillaMn, sp);
                int[] fr = resolveSliceRange(forgeMn, sp);
                if (vr == null || fr == null) return new String[]{V_UNKNOWN, "Unparseable slice"};
                if (fr[0] < 0) return new String[]{V_BROKEN, "Slice boundary disappeared in Forge"};
                if (vr[0] < 0) return new String[]{V_UNKNOWN, "Slice not found in vanilla"};
                List<Integer> vm = findConstantMatches(vanillaMn, cs, vr[0], vr[1]);
                List<Integer> fm = findConstantMatches(forgeMn, cs, fr[0], fr[1]);
                if (vm == null || fm == null) return new String[]{V_UNKNOWN, "Constant spec unparseable"};
                if (vm.isEmpty()) return new String[]{V_UNKNOWN, "Constant not found in vanilla"};
                if (fm.isEmpty()) return new String[]{V_BROKEN, "Constant disappeared in Forge"};
                if (cs.ordinal >= 0 && cs.ordinal >= fm.size()) return new String[]{V_BROKEN, "Constant ordinal out of range in Forge"};
                if (cs.ordinal < 0 && vm.size() != fm.size()) return new String[]{V_BROKEN, "Constant match count changed: " + vm.size() + "->" + fm.size()};
            }
            return new String[]{V_UNAFFECTED, "Constant target preserved"};
        }

        // Collect @At specs
        List<AtSpec> ats = new ArrayList<>();
        Object atObj = getAnnValue(ann, "at");
        if (atObj instanceof AnnotationNode aan) ats.add(parseAt(aan, refmap, mixinClass, remap));
        else if (atObj instanceof List<?> list) {
            for (Object o : list) if (o instanceof AnnotationNode aan) ats.add(parseAt(aan, refmap, mixinClass, remap));
        }

        // @ModifyReturnValue has implicit RETURN @At if at is omitted
        if ("@ModifyReturnValue".equals(annType) && ats.isEmpty()) {
            AtSpec retAt = new AtSpec();
            retAt.value = "RETURN";
            ats.add(retAt);
        }
        // @WrapOperation can target constant instead of at
        if ("@WrapOperation".equals(annType) && ats.isEmpty()) {
            Object cObj = getAnnValue(ann, "constant");
            if (cObj != null) {
                return evaluateInjection(interOwner, vanillaMn, forgeMn, "@ModifyConstant", ann, handlerMn, refmap, mixinClass, defaultRemap);
            }
        }
        if (ats.isEmpty()) {
            return new String[]{V_UNKNOWN, "No @At specified"};
        }

        Frame<BasicValue>[] vFrames = null;
        Frame<BasicValue>[] fFrames = null;
        boolean needFrames = capturesLocals || "@ModifyVariable".equals(annType) || !localParamAnns.isEmpty();

        List<String> notes = new ArrayList<>();
        for (AtSpec at : ats) {
            SliceSpec sp = slices.get(at.sliceId);
            int[] vr = resolveSliceRange(vanillaMn, sp);
            int[] fr = resolveSliceRange(forgeMn, sp);
            if (vr == null || fr == null) return new String[]{V_UNKNOWN, "Unparseable slice"};
            if (vr[0] < 0) return new String[]{V_UNKNOWN, "Slice not matched in vanilla"};
            if (fr[0] < 0) return new String[]{V_BROKEN, "Slice boundary disappeared in Forge"};

            List<Integer> vm = findAtMatches(vanillaMn, at, vr[0], vr[1]);
            List<Integer> fm = findAtMatches(forgeMn, at, fr[0], fr[1]);
            if (vm == null || fm == null) {
                return new String[]{V_UNKNOWN, "Unsupported/unparseable @At(" + at.value + ")"};
            }
            if (vm.isEmpty()) {
                return new String[]{V_UNKNOWN, "Target not matched in vanilla: " + at.value + " " + at.target};
            }
            if (fm.isEmpty()) {
                return new String[]{V_BROKEN, "Target disappeared in Forge: " + at.value + " " + at.target};
            }

            // Pick target instruction index(es) to compare
            List<Integer> vPicked = new ArrayList<>();
            List<Integer> fPicked = new ArrayList<>();
            if (at.ordinal >= 0) {
                if (at.ordinal >= vm.size()) return new String[]{V_UNKNOWN, "Ordinal " + at.ordinal + " >= vanilla matches " + vm.size()};
                if (at.ordinal >= fm.size()) return new String[]{V_BROKEN, "Ordinal " + at.ordinal + " >= Forge matches " + fm.size()};
                if ("RETURN".equals(at.value) && vm.size() != fm.size()) {
                    // Check if Forge inserted early returns before the target return
                    return new String[]{V_BROKEN, "RETURN count changed (" + vm.size() + "->" + fm.size() + ") with ordinal=" + at.ordinal};
                }
                vPicked.add(vm.get(at.ordinal));
                fPicked.add(fm.get(at.ordinal));
            } else {
                // No ordinal: check count change for non-HEAD/TAIL/RETURN
                if (!"HEAD".equals(at.value) && !"TAIL".equals(at.value) && !"RETURN".equals(at.value)) {
                    if (vm.size() != fm.size()) {
                        return new String[]{V_BROKEN, "Match count changed in Forge: " + vm.size() + "->" + fm.size() + " for " + at.value + " " + at.target};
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
                    return new String[]{V_UNKNOWN, "ASM frame analysis failed"};
                }
                int firstLocal = firstNonParamSlot(vanillaMn);

                for (int k = 0; k < Math.min(vPicked.size(), fPicked.size()); k++) {
                    int vi = vPicked.get(k);
                    int fi = fPicked.get(k);
                    List<String> vLocs = getLocalTypesAt(vFrames, vi, firstLocal);
                    List<String> fLocs = getLocalTypesAt(fFrames, fi, firstLocal);
                    if (vLocs == null || fLocs == null) return new String[]{V_UNKNOWN, "Unreachable frame at injection point"};

                    if (capturesLocals) {
                        // Handler captures prefix of locals after CI/CIR parameter
                        int ciIdx = -1;
                        for (int p = 0; p < handlerArgs.length; p++) {
                            String d = handlerArgs[p].getDescriptor();
                            if (d.contains("CallbackInfo")) { ciIdx = p; break; }
                        }
                        int capturedCount = ciIdx >= 0 ? (handlerArgs.length - ciIdx - 1) : 0;
                        // Subtract @Local/@Share parameters from LocalCapture tail
                        int nonCaptureExtra = localParamAnns.size();
                        int effectiveCaptured = Math.max(0, capturedCount - nonCaptureExtra);
                        if (effectiveCaptured > 0) {
                            List<String> vPrefix = nonTopPrefix(vLocs, effectiveCaptured);
                            List<String> fPrefix = nonTopPrefix(fLocs, effectiveCaptured);
                            if (!vPrefix.equals(fPrefix)) {
                                return new String[]{V_BROKEN, "LocalCapture LVT changed (" + localsMode + "): vanilla=" + vPrefix + " forge=" + fPrefix};
                            }
                        } else if (!vLocs.equals(fLocs)) {
                            return new String[]{V_BROKEN, "LocalCapture LVT changed (" + localsMode + "): vanilla=" + vLocs + " forge=" + fLocs};
                        }
                    }

                    if ("@ModifyVariable".equals(annType)) {
                        Boolean argsOnly = (Boolean) getAnnValue(ann, "argsOnly");
                        if (Boolean.TRUE.equals(argsOnly)) {
                            // Method signature args didn't change
                            continue;
                        }
                        Object nameObj = getAnnValue(ann, "name");
                        if (nameObj != null) {
                            return new String[]{V_UNKNOWN, "@ModifyVariable uses LVT name=" + nameObj};
                        }
                        Type modType = Type.getReturnType(handlerMn.desc);
                        String targetDesc = modType.getDescriptor();
                        Integer varIndex = (Integer) getAnnValue(ann, "index");
                        Integer varOrdinal = (Integer) getAnnValue(ann, "ordinal");
                        if (varIndex != null && varIndex >= 0) {
                            // Check slot type at exact index
                            String vt = slotType(vFrames[vi], varIndex);
                            String ft = slotType(fFrames[fi], varIndex);
                            if (!Objects.equals(vt, ft)) {
                                return new String[]{V_BROKEN, "@ModifyVariable index=" + varIndex + " type changed: " + vt + "->" + ft};
                            }
                        } else {
                            int vCnt = countMatchingSlots(vFrames[vi], targetDesc);
                            int fCnt = countMatchingSlots(fFrames[fi], targetDesc);
                            if (vCnt != fCnt) {
                                return new String[]{V_BROKEN, "@ModifyVariable local count for " + targetDesc + " changed: " + vCnt + "->" + fCnt};
                            }
                            if (varOrdinal != null && varOrdinal >= 0 && varOrdinal >= fCnt) {
                                return new String[]{V_BROKEN, "@ModifyVariable ordinal=" + varOrdinal + " out of range (" + fCnt + ")"};
                            }
                        }
                    }

                    for (int li = 0; li < localParamAnns.size(); li++) {
                        AnnotationNode lann = localParamAnns.get(li);
                        Boolean argsOnly = (Boolean) getAnnValue(lann, "argsOnly");
                        if (Boolean.TRUE.equals(argsOnly)) continue;
                        Type ltype = localParamTypes.get(li);
                        // Unwrap LocalRef types (LocalIntRef, LocalRef, etc.) -> conservatively compare all local slots if generic LocalRef
                        String ldesc = ltype.getDescriptor();
                        if (ldesc.contains("mixinextras/sugar/ref/")) {
                            if (!vLocs.equals(fLocs)) {
                                return new String[]{V_BROKEN, "MixinExtras @Local ref LVT changed"};
                            }
                        } else {
                            Integer lIndex = (Integer) getAnnValue(lann, "index");
                            if (lIndex != null && lIndex >= 0) {
                                if (!Objects.equals(slotType(vFrames[vi], lIndex), slotType(fFrames[fi], lIndex))) {
                                    return new String[]{V_BROKEN, "@Local index=" + lIndex + " slot changed"};
                                }
                            } else {
                                int vCnt = countMatchingSlots(vFrames[vi], ldesc);
                                int fCnt = countMatchingSlots(fFrames[fi], ldesc);
                                if (vCnt != fCnt) {
                                    return new String[]{V_BROKEN, "@Local count for " + ldesc + " changed: " + vCnt + "->" + fCnt};
                                }
                            }
                        }
                    }
                }
            }
            notes.add(at.value + (at.target != null ? " " + at.target : ""));
        }

        return new String[]{V_UNAFFECTED, "OK: " + String.join("; ", notes)};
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

    static String formatInjectionPoint(AnnotationNode ann, String annType, Refmap refmap, String mixinClass, boolean defaultRemap) {
        if ("@Overwrite".equals(annType) || "@WrapMethod".equals(annType)) return annType.substring(1);
        Boolean ar = (Boolean) getAnnValue(ann, "remap");
        boolean remap = ar != null ? ar : defaultRemap;
        List<String> parts = new ArrayList<>();
        Object atObj = getAnnValue(ann, "at");
        if (atObj instanceof AnnotationNode aan) parts.add(formatAt(parseAt(aan, refmap, mixinClass, remap)));
        else if (atObj instanceof List<?> list) {
            for (Object o : list) if (o instanceof AnnotationNode aan) parts.add(formatAt(parseAt(aan, refmap, mixinClass, remap)));
        }
        Object cObj = getAnnValue(ann, "constant");
        if (cObj != null) parts.add("CONSTANT");
        Object locObj = getAnnValue(ann, "locals");
        if (locObj instanceof String[] arr && arr.length == 2 && !"NO_CAPTURE".equals(arr[1])) {
            parts.add("locals=" + arr[1]);
        }
        return String.join(" | ", parts);
    }

    static String formatAt(AtSpec at) {
        StringBuilder sb = new StringBuilder();
        sb.append(at.value != null ? at.value : "?");
        if (at.target != null && !at.target.isEmpty()) sb.append(" ").append(at.target);
        if (at.ordinal >= 0) sb.append(" [ordinal=").append(at.ordinal).append("]");
        return sb.toString();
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

    static void scanModJarBytes(
            byte[] jarBytes,
            String topModSlug,
            boolean isRenderMod,
            boolean isFabricApiRoot,
            Set<String> fabricApiSubModIds,
            Map<String, MethodId> forgeModMethods,
            Map<String, ClassNode> vanillaInterClasses,
            Map<String, ClassNode> forgeInterClasses,
            List<OverlapRow> rows,
            Set<String> seenMixinKeys,
            int[] stats // [0]=jarsScanned, [1]=mixinClasses, [2]=injectionsTotal
    ) throws IOException {
        Map<String, byte[]> entries = new HashMap<>();
        try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(jarBytes))) {
            ZipEntry ze;
            while ((ze = zis.getNextEntry()) != null) {
                if (!ze.isDirectory()) {
                    entries.put(ze.getName(), zis.readAllBytes());
                }
            }
        } catch (Exception e) {
            return;
        }

        String modId = null;
        JsonObject fmj = null;
        if (entries.containsKey("fabric.mod.json")) {
            try {
                fmj = JsonParser.parseString(new String(entries.get("fabric.mod.json"), StandardCharsets.UTF_8)).getAsJsonObject();
                if (fmj.has("id")) modId = fmj.get("id").getAsString();
            } catch (Exception ignored) {
            }
        }

        if (isFabricApiRoot && modId != null) {
            fabricApiSubModIds.add(modId);
        }
        if (!isFabricApiRoot && modId != null && fabricApiSubModIds.contains(modId)) {
            // Skip bundled Fabric API sub-module already counted under fabric-api
            return;
        }

        stats[0]++;

        // Parse mixins declared in fabric.mod.json
        if (fmj != null && fmj.has("mixins") && fmj.get("mixins").isJsonArray()) {
            for (JsonElement el : fmj.getAsJsonArray("mixins")) {
                String cfgName = null;
                if (el.isJsonPrimitive()) cfgName = el.getAsString();
                else if (el.isJsonObject() && el.getAsJsonObject().has("config")) {
                    cfgName = el.getAsJsonObject().get("config").getAsString();
                }
                if (cfgName == null || !entries.containsKey(cfgName)) continue;
                parseMixinConfig(
                        entries, cfgName, topModSlug, isRenderMod,
                        forgeModMethods, vanillaInterClasses, forgeInterClasses,
                        rows, seenMixinKeys, stats
                );
            }
        }

        // Recurse into nested META-INF/jars/*.jar
        for (Map.Entry<String, byte[]> e : entries.entrySet()) {
            if (e.getKey().startsWith("META-INF/jars/") && e.getKey().endsWith(".jar")) {
                scanModJarBytes(
                        e.getValue(), topModSlug, isRenderMod, isFabricApiRoot, fabricApiSubModIds,
                        forgeModMethods, vanillaInterClasses, forgeInterClasses,
                        rows, seenMixinKeys, stats
                );
            }
        }
    }

    static void parseMixinConfig(
            Map<String, byte[]> entries,
            String cfgName,
            String topModSlug,
            boolean isRenderMod,
            Map<String, MethodId> forgeModMethods,
            Map<String, ClassNode> vanillaInterClasses,
            Map<String, ClassNode> forgeInterClasses,
            List<OverlapRow> rows,
            Set<String> seenMixinKeys,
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

        List<String> mixinRelNames = new ArrayList<>();
        for (String sec : new String[]{"mixins", "client", "server"}) {
            if (cfg.has(sec) && cfg.get(sec).isJsonArray()) {
                for (JsonElement el : cfg.getAsJsonArray(sec)) {
                    if (el.isJsonPrimitive()) mixinRelNames.add(el.getAsString());
                }
            }
        }

        for (String rel : mixinRelNames) {
            String clsInternal = (pkg.isEmpty() ? "" : pkg + "/") + rel.replace('.', '/');
            byte[] clsBytes = entries.get(clsInternal + ".class");
            if (clsBytes == null) continue;
            stats[1]++;
            analyzeMixinClass(
                    clsBytes, clsInternal, refmap, topModSlug, isRenderMod,
                    forgeModMethods, vanillaInterClasses, forgeInterClasses,
                    rows, seenMixinKeys, stats
            );
        }
    }

    static void analyzeMixinClass(
            byte[] clsBytes,
            String mixinClass,
            Refmap refmap,
            String topModSlug,
            boolean isRenderMod,
            Map<String, MethodId> forgeModMethods,
            Map<String, ClassNode> vanillaInterClasses,
            Map<String, ClassNode> forgeInterClasses,
            List<OverlapRow> rows,
            Set<String> seenMixinKeys,
            int[] stats
    ) {
        ClassNode cn = readClassNode(clsBytes);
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
                    ClassNode vcn = vanillaInterClasses.get(targetClass);
                    ClassNode fcn = forgeInterClasses.get(targetClass);
                    if (vcn == null || fcn == null) continue;

                    for (String sel : rawMethods) {
                        boolean isWildcard = "*".equals(sel) || (sel != null && sel.endsWith("*"));
                        Integer reqVal = (Integer) getAnnValue(an, "require");
                        boolean isOptional = (reqVal != null && reqVal == 0) || isWildcard || rawMethods.size() > 1;
                        List<MethodNode> matchedVanilla = resolveTargetMethods(vcn, sel, "@Overwrite".equals(annType) ? mn.desc : null);
                        for (MethodNode vmn : matchedVanilla) {
                            String mKey = targetClass + "#" + vmn.name + vmn.desc;
                            MethodId mid = forgeModMethods.get(mKey);
                            if (mid == null) continue; // Not modified by Forge

                            MethodNode fmn = findMethod(fcn, vmn.name, vmn.desc);
                            String dedupKey = topModSlug + "|" + mixinClass + "#" + mn.name + mn.desc + "|" + annType + "|" + mKey;
                            if (!seenMixinKeys.add(dedupKey)) continue;

                            String[] verdict;
                            if (fmn == null) {
                                verdict = new String[]{V_BROKEN, "Method signature removed/changed in Forge"};
                            } else {
                                verdict = evaluateInjection(targetClass, vmn, fmn, annType, an, mn, refmap, mixinClass, mRemap);
                            }
                            // Skip non-applicable hits from wildcard/multi-method/require=0 when target doesn't exist in vanilla either
                            if (isOptional && V_UNKNOWN.equals(verdict[0]) && verdict[1] != null
                                    && (verdict[1].startsWith("Target not matched in vanilla") || verdict[1].startsWith("Slice not matched in vanilla"))) {
                                continue;
                            }

                            OverlapRow row = new OverlapRow();
                            row.classDisplay = mid.displayClass();
                            row.methodDisplay = mid.displayMethod();
                            row.methodKey = mKey;
                            row.modSlug = topModSlug;
                            row.isRenderMod = isRenderMod;
                            row.annotationType = annType;
                            row.injectionPoint = formatInjectionPoint(an, annType, refmap, mixinClass, mRemap);
                            row.verdict = verdict[0];
                            row.detail = verdict[1];
                            rows.add(row);
                        }
                    }
                }
            }
        }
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
        if ("*".equals(name)) {
            out.addAll(targetCn.methods);
            return out;
        }
        for (MethodNode mn : targetCn.methods) {
            if (name != null && !name.equals(mn.name)) continue;
            if (desc != null && !desc.equals(mn.desc)) continue;
            out.add(mn);
        }
        // Fallback: if exact desc failed for @Overwrite (e.g. refmap had name+desc vs name only)
        if (out.isEmpty() && name != null && desc != null && fallbackDesc != null) {
            for (MethodNode mn : targetCn.methods) {
                if (name.equals(mn.name)) out.add(mn);
            }
        }
        return out;
    }

    static MethodNode findMethod(ClassNode cn, String name, String desc) {
        for (MethodNode mn : cn.methods) {
            if (mn.name.equals(name) && mn.desc.equals(desc)) return mn;
        }
        return null;
    }

    // ==================== MAIN ====================

    static String csvEscape(String s) {
        if (s == null) return "";
        if (s.contains(",") || s.contains("\"") || s.contains("\n") || s.contains("\r")) {
            return "\"" + s.replace("\"", "\"\"") + "\"";
        }
        return s;
    }

    public static void main(String[] args) throws Exception {
        long t0 = System.currentTimeMillis();
        System.out.println("Loading mappings...");
        MappingIndex mappings = new MappingIndex();
        mappings.load();
        mappings.loadHierarchyFromJar(VANILLA_SRG_CLIENT_JAR);
        mappings.loadHierarchyFromJar(VANILLA_SRG_SERVER_JAR);
        INTER_PARENTS_GLOBAL = mappings.interParents;
        Remapper srgToInter = mappings.createSrgToInterRemapper();

        // Verify key sample mappings
        System.out.println("=== SAMPLE MAPPINGS VERIFICATION ===");
        System.out.println("LivingEntity -> " + srgToInter.map("net/minecraft/world/entity/LivingEntity")
                + " m_6475_ -> " + srgToInter.mapMethodName("net/minecraft/world/entity/LivingEntity", "m_6475_", "(Lnet/minecraft/world/damagesource/DamageSource;F)V"));
        System.out.println("ServerPlayerGameMode -> " + srgToInter.map("net/minecraft/server/level/ServerPlayerGameMode")
                + " m_9280_ -> " + srgToInter.mapMethodName("net/minecraft/server/level/ServerPlayerGameMode", "m_9280_", "(Lnet/minecraft/core/BlockPos;)Z"));
        System.out.println("ItemStack -> " + srgToInter.map("net/minecraft/world/item/ItemStack"));
        System.out.println("Explosion -> " + srgToInter.map("net/minecraft/world/level/Explosion")
                + " m_46061_ -> " + srgToInter.mapMethodName("net/minecraft/world/level/Explosion", "m_46061_", "()V")
                + " m_46075_ -> " + srgToInter.mapMethodName("net/minecraft/world/level/Explosion", "m_46075_", "(Z)V"));
        System.out.println("ChatScreen -> " + srgToInter.map("net/minecraft/client/gui/screens/ChatScreen")
                + " m_241797_ -> " + srgToInter.mapMethodName("net/minecraft/client/gui/screens/ChatScreen", "m_241797_", "(Ljava/lang/String;Z)Z"));

        System.out.println("Loading vanilla SRG & Forge patched class jars...");
        Map<String, byte[]> vanillaBytes = loadClassBytes(VANILLA_SRG_CLIENT_JAR, VANILLA_SRG_SERVER_JAR);
        Map<String, byte[]> forgeBytes = loadClassBytes(FORGE_PATCHED_JAR);

        System.out.println("Extracting Forge-modified vanilla methods from 662 source patches...");
        PatchExtractionResult pe = extractModifiedMethods(mappings, srgToInter, vanillaBytes, forgeBytes);
        System.out.printf("Patches=%d Hunks=%d (addOnly=%d, matchedToMethod=%d, header/field/addedOnly=%d)%n",
                pe.patchFiles, pe.totalHunks, pe.addOnlyHunks, pe.hunksMatchedToMethod, pe.hunksHeaderOrFieldOrAddedOnly);
        System.out.printf("ModifiedVanillaMethods=%d (normal=%d, init=%d, clinit=%d, synth/lambda=%d), AddedForgeMethods=%d, ClassHeaderModified=%d%n",
                pe.modifiedVanillaMethods.size(), pe.modifiedNormalMethods, pe.modifiedConstructors,
                pe.modifiedClinit, pe.modifiedLambdasOrSynthetics, pe.addedForgeMethods, pe.classHeaderModifiedClasses.size());

        // Remap all classes that have modified vanilla methods to Intermediary
        Map<String, ClassNode> vanillaInterClasses = new HashMap<>();
        Map<String, ClassNode> forgeInterClasses = new HashMap<>();
        Set<String> mojClassesNeeded = new HashSet<>();
        for (MethodId mid : pe.modifiedVanillaMethods.values()) {
            mojClassesNeeded.add(mid.mojOwner);
        }
        for (String mojCls : mojClassesNeeded) {
            byte[] vb = vanillaBytes.get(mojCls);
            byte[] fb = forgeBytes.get(mojCls);
            if (vb != null && fb != null) {
                String interCls = srgToInter.map(mojCls);
                vanillaInterClasses.put(interCls, remapClassNode(vb, srgToInter));
                forgeInterClasses.put(interCls, remapClassNode(fb, srgToInter));
            }
        }
        System.out.println("Remapped " + vanillaInterClasses.size() + " modified Minecraft classes to Intermediary.");

        // Print modified methods for S1-S5 sanity check
        System.out.println("=== S1-S5 MODIFIED METHODS CHECK ===");
        for (String check : new String[]{
                "net/minecraft/world/entity/LivingEntity",
                "net/minecraft/server/level/ServerPlayerGameMode",
                "net/minecraft/world/item/ItemStack",
                "net/minecraft/world/level/Explosion",
                "net/minecraft/client/gui/screens/ChatScreen"
        }) {
            long cnt = pe.modifiedVanillaMethods.values().stream().filter(m -> m.mojOwner.equals(check)).count();
            System.out.println("  " + check + ": " + cnt + " modified vanilla methods");
        }

        // Load manifest and scan Fabric API + Top 100 mods
        JsonObject manifest = JsonParser.parseString(Files.readString(MANIFEST_JSON, StandardCharsets.UTF_8)).getAsJsonObject();
        List<OverlapRow> rows = new ArrayList<>();
        Set<String> seenMixinKeys = new HashSet<>();
        Set<String> fabricApiSubModIds = new HashSet<>();
        int[] stats = new int[3];

        Path fapiPath = Paths.get(manifest.getAsJsonObject("fabric_api").get("local_path").getAsString());
        System.out.println("Scanning Fabric API: " + fapiPath.getFileName());
        scanModJarBytes(Files.readAllBytes(fapiPath), "fabric-api", false, true, fabricApiSubModIds,
                pe.modifiedVanillaMethods, vanillaInterClasses, forgeInterClasses, rows, seenMixinKeys, stats);
        System.out.println("  Fabric API sub-mod IDs captured: " + fabricApiSubModIds.size() + ", overlap rows so far: " + rows.size());

        JsonArray topMods = manifest.getAsJsonArray("top_mods");
        for (JsonElement el : topMods) {
            JsonObject m = el.getAsJsonObject();
            String slug = m.get("slug").getAsString();
            boolean isRender = m.get("is_render_mod").getAsBoolean();
            Path p = Paths.get(m.get("local_path").getAsString());
            if (!Files.exists(p)) continue;
            scanModJarBytes(Files.readAllBytes(p), slug, isRender, false, fabricApiSubModIds,
                    pe.modifiedVanillaMethods, vanillaInterClasses, forgeInterClasses, rows, seenMixinKeys, stats);
        }
        System.out.printf("Scanned jars=%d, mixinClasses=%d, totalInjections=%d, overlapRows=%d in %dms%n",
                stats[0], stats[1], stats[2], rows.size(), System.currentTimeMillis() - t0);

        // Sort rows cleanly
        rows.sort(Comparator.comparing((OverlapRow r) -> r.classDisplay)
                .thenComparing(r -> r.methodDisplay)
                .thenComparing(r -> r.modSlug)
                .thenComparing(r -> r.annotationType));

        // Write reports/01-pilot/overlap.csv
        Files.createDirectories(OUT_CSV.getParent());
        try (PrintWriter pw = new PrintWriter(Files.newBufferedWriter(OUT_CSV, StandardCharsets.UTF_8))) {
            // UTF-8 BOM not needed, standard UTF-8 CSV
            pw.println("类,方法,模组,渲染模组,注入类型,注入点,判断");
            for (OverlapRow r : rows) {
                pw.printf("%s,%s,%s,%s,%s,%s,%s%n",
                        csvEscape(r.classDisplay),
                        csvEscape(r.methodDisplay),
                        csvEscape(r.modSlug),
                        r.isRenderMod ? "是" : "否",
                        csvEscape(r.annotationType),
                        csvEscape(r.injectionPoint),
                        csvEscape(r.verdict));
            }
        }

        // Compute summary statistics (Non-render vs Render vs All)
        JsonObject summary = new JsonObject();
        int totalModified = pe.modifiedVanillaMethods.size();
        summary.addProperty("patch_files", pe.patchFiles);
        summary.addProperty("total_hunks", pe.totalHunks);
        summary.addProperty("add_only_hunks", pe.addOnlyHunks);
        summary.addProperty("total_modified_vanilla_methods", totalModified);
        summary.addProperty("modified_normal_methods", pe.modifiedNormalMethods);
        summary.addProperty("modified_constructors", pe.modifiedConstructors);
        summary.addProperty("modified_clinit", pe.modifiedClinit);
        summary.addProperty("modified_lambdas_synthetics", pe.modifiedLambdasOrSynthetics);
        summary.addProperty("added_forge_methods", pe.addedForgeMethods);
        summary.addProperty("class_header_modified_classes", pe.classHeaderModifiedClasses.size());
        summary.addProperty("total_overlap_rows", rows.size());

        summary.add("non_render", computeGroupStats(rows, false, totalModified));
        summary.add("render_only", computeGroupStats(rows, true, totalModified));
        summary.add("all_mods", computeGroupStatsAll(rows, totalModified));

        // Per-mod overlap ranking (non-render, excluding fabric-api)
        Map<String, Set<String>> modOverlapMethods = new HashMap<>();
        Map<String, Integer> modOverlapRows = new HashMap<>();
        Map<String, Integer> modBrokenRows = new HashMap<>();
        for (OverlapRow r : rows) {
            if (r.isRenderMod || "fabric-api".equals(r.modSlug)) continue;
            modOverlapMethods.computeIfAbsent(r.modSlug, k -> new HashSet<>()).add(r.methodKey);
            modOverlapRows.merge(r.modSlug, 1, Integer::sum);
            if (V_BROKEN.equals(r.verdict) || V_OVERWRITE.equals(r.verdict)) {
                modBrokenRows.merge(r.modSlug, 1, Integer::sum);
            }
        }
        List<String> rankedMods = new ArrayList<>(modOverlapMethods.keySet());
        rankedMods.sort(Comparator.comparingInt((String s) -> modOverlapMethods.get(s).size())
                .thenComparingInt((String s) -> modOverlapRows.get(s)).reversed());

        JsonArray top20 = new JsonArray();
        System.out.println("\n=== TOP 20 NON-RENDER MODS BY OVERLAPPING FORGE-MODIFIED METHODS ===");
        for (int i = 0; i < Math.min(20, rankedMods.size()); i++) {
            String s = rankedMods.get(i);
            int mc = modOverlapMethods.get(s).size();
            int rc = modOverlapRows.get(s);
            int bc = modBrokenRows.getOrDefault(s, 0);
            System.out.printf("  %2d. %-30s methods=%3d injections=%3d broken/overwrite=%3d%n", i + 1, s, mc, rc, bc);
            JsonObject o = new JsonObject();
            o.addProperty("slug", s);
            o.addProperty("overlap_methods", mc);
            o.addProperty("overlap_injections", rc);
            o.addProperty("broken_or_overwrite_injections", bc);
            top20.add(o);
        }
        summary.add("top_non_render_overlap_mods", top20);

        // Print Fabric API hits on S2 (ServerPlayerGameMode.m_9280_)
        System.out.println("\n=== OVERLAP ON S2 (ServerPlayerGameMode.m_9280_) ===");
        for (OverlapRow r : rows) {
            if (r.classDisplay.contains("ServerPlayerGameMode") && r.methodDisplay.contains("m_9280_")) {
                System.out.printf("  [%s] %s | %s | %s | %s%n", r.modSlug, r.annotationType, r.injectionPoint, r.verdict, r.detail);
            }
        }

        // Print unknown sample reasons (non-render)
        System.out.println("\n=== UNKNOWN VERDICT SAMPLE (NON-RENDER, UP TO 25) ===");
        int uc = 0;
        for (OverlapRow r : rows) {
            if (!r.isRenderMod && V_UNKNOWN.equals(r.verdict)) {
                System.out.printf("  [%s] %s#%s | %s | %s | %s%n", r.modSlug, r.classDisplay, r.methodDisplay, r.annotationType, r.injectionPoint, r.detail);
                if (++uc >= 25) break;
            }
        }

        Files.writeString(OUT_SUMMARY, new GsonBuilder().setPrettyPrinting().create().toJson(summary), StandardCharsets.UTF_8);
        System.out.println("\n=== SUMMARY JSON ===");
        System.out.println("Non-render: " + summary.get("non_render"));
        System.out.println("Render-only: " + summary.get("render_only"));
        System.out.println("All mods: " + summary.get("all_mods"));
        System.out.println("Wrote " + OUT_CSV + " and " + OUT_SUMMARY);
    }

    static JsonObject computeGroupStats(List<OverlapRow> rows, boolean renderFlag, int totalModified) {
        List<OverlapRow> filtered = rows.stream().filter(r -> r.isRenderMod == renderFlag).toList();
        return summarizeFiltered(filtered, totalModified);
    }

    static JsonObject computeGroupStatsAll(List<OverlapRow> rows, int totalModified) {
        return summarizeFiltered(rows, totalModified);
    }

    static JsonObject summarizeFiltered(List<OverlapRow> list, int totalModified) {
        // Method-level worst-case verdict: Overwrite > Broken > Unknown > Unaffected
        Map<String, Integer> worstRank = new HashMap<>();
        int rowUnaffected = 0, rowBroken = 0, rowOverwrite = 0, rowUnknown = 0;
        for (OverlapRow r : list) {
            int rank = switch (r.verdict) {
                case V_OVERWRITE -> { rowOverwrite++; yield 3; }
                case V_BROKEN -> { rowBroken++; yield 2; }
                case V_UNKNOWN -> { rowUnknown++; yield 1; }
                default -> { rowUnaffected++; yield 0; }
            };
            worstRank.merge(r.methodKey, rank, Math::max);
        }
        int mOverwrite = 0, mBroken = 0, mUnknown = 0, mUnaffected = 0;
        for (int rank : worstRank.values()) {
            if (rank == 3) mOverwrite++;
            else if (rank == 2) mBroken++;
            else if (rank == 1) mUnknown++;
            else mUnaffected++;
        }
        int mInjected = worstRank.size();
        int mMustHandwrite = mOverwrite + mBroken;
        JsonObject o = new JsonObject();
        o.addProperty("injection_rows_total", list.size());
        o.addProperty("injection_rows_unaffected", rowUnaffected);
        o.addProperty("injection_rows_broken", rowBroken);
        o.addProperty("injection_rows_overwrite", rowOverwrite);
        o.addProperty("injection_rows_unknown", rowUnknown);
        o.addProperty("methods_injected", mInjected);
        o.addProperty("methods_unaffected", mUnaffected);
        o.addProperty("methods_broken", mBroken);
        o.addProperty("methods_overwrite", mOverwrite);
        o.addProperty("methods_unknown", mUnknown);
        o.addProperty("methods_must_handwrite", mMustHandwrite);
        o.addProperty("must_handwrite_pct_of_all_modified", totalModified > 0 ? Math.round(10000.0 * mMustHandwrite / totalModified) / 100.0 : 0.0);
        o.addProperty("unknown_pct_of_injected", mInjected > 0 ? Math.round(10000.0 * mUnknown / mInjected) / 100.0 : 0.0);
        o.addProperty("unknown_pct_of_all_modified", totalModified > 0 ? Math.round(10000.0 * mUnknown / totalModified) / 100.0 : 0.0);
        return o;
    }
}
