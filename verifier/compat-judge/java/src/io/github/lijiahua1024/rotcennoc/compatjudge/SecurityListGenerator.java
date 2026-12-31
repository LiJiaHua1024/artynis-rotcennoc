package io.github.lijiahua1024.rotcennoc.compatjudge;

import com.google.gson.GsonBuilder;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.MethodNode;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Generates {@code security-lists.json} directly from the official Mojang ProGuard mappings,
 * MCPConfig {@code joined.tsrg}, Fabric Intermediary v2 mappings, and the vanilla client/server
 * SRG jars (task 30, item 1).
 *
 * <p>Produces:
 * <ul>
 *   <li>All client-only classes (present in client jar, absent from server jar) by runtime
 *       Intermediary internal name and Mojang internal name.</li>
 *   <li>All client-only methods and fields on common classes by runtime Intermediary signature.</li>
 *   <li>All sensitive MC/Mojang owners and members (browser/URI launch, HTTP download, login
 *       token/session/auth access) resolved to exact runtime Intermediary, SRG, and Mojang names.</li>
 * </ul>
 *
 * <p>Usage: SecurityListGenerator rules.json mojang-map.txt mcp-config.zip intermediary.jar
 * client-srg.jar server-srg.jar out.json
 */
public final class SecurityListGenerator {
    private static final Map<String, String> PRIMITIVE_DESC = Map.of(
            "void", "V",
            "boolean", "Z",
            "byte", "B",
            "char", "C",
            "short", "S",
            "int", "I",
            "long", "J",
            "float", "F",
            "double", "D"
    );

    private static final Set<String> GENERIC_SHORT_NAMES = Set.of(
            "get", "set", "put", "add", "run", "open", "read", "load", "save", "init", "close", "name"
    );

    private final Map<String, String> mojToObf = new HashMap<>();
    private final Map<String, String> obfToMoj = new HashMap<>();
    private final Map<String, String> obfToInter = new HashMap<>();
    private final Map<String, List<String[]>> mojMethods = new HashMap<>();
    private final Map<String, Map<String, String>> mojFields = new HashMap<>();
    private final Map<String, Map<String, String>> obfMethodToSrg = new HashMap<>();
    private final Map<String, Map<String, String>> obfMethodToInter = new HashMap<>();
    private final Map<String, Map<String, String>> obfFieldToSrg = new HashMap<>();
    private final Map<String, Map<String, String>> obfFieldToInter = new HashMap<>();
    private final Map<String, Map<String, String>> srgMethodToInter = new HashMap<>();
    private final Map<String, String> globalSrgMethodToInter = new HashMap<>();
    private final Map<String, Map<String, String>> srgFieldToInter = new HashMap<>();

    public static void main(String[] args) throws IOException {
        if (args.length != 7) {
            System.err.println("Usage: SecurityListGenerator rules.json mojang-map.txt mcp.zip intermediary.jar "
                    + "client-srg.jar server-srg.jar out.json");
            System.exit(2);
        }
        Rules rules = Rules.load(Path.of(args[0]));
        SecurityListGenerator gen = new SecurityListGenerator();
        gen.loadMappings(Path.of(args[1]), Path.of(args[2]), Path.of(args[3]));
        Map<String, Object> report = gen.build(rules, Path.of(args[4]), Path.of(args[5]));
        Path out = Path.of(args[6]);
        if (out.getParent() != null) {
            Files.createDirectories(out.getParent());
        }
        Files.writeString(out, new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create().toJson(report) + "\n",
                StandardCharsets.UTF_8);
    }

    private void loadMappings(Path mojangMap, Path mcpZip, Path intermediaryJar) throws IOException {
        try (BufferedReader br = Files.newBufferedReader(mojangMap, StandardCharsets.UTF_8)) {
            String curMoj = null;
            String line;
            while ((line = br.readLine()) != null) {
                if (line.isEmpty() || line.startsWith("#")) {
                    continue;
                }
                if (!Character.isWhitespace(line.charAt(0))) {
                    int arrow = line.indexOf(" -> ");
                    if (arrow > 0 && line.endsWith(":")) {
                        String moj = line.substring(0, arrow).trim().replace('.', '/');
                        String obf = line.substring(arrow + 4, line.length() - 1).trim().replace('.', '/');
                        mojToObf.put(moj, obf);
                        obfToMoj.put(obf, moj);
                        curMoj = moj;
                    }
                } else if (curMoj != null) {
                    String body = line.trim();
                    int arrow = body.indexOf(" -> ");
                    if (arrow < 0) {
                        continue;
                    }
                    String left = body.substring(0, arrow).trim();
                    String obfName = body.substring(arrow + 4).trim();
                    while (true) {
                        int colon = left.indexOf(':');
                        int space = left.indexOf(' ');
                        if (colon > 0 && (space < 0 || colon < space)
                                && left.substring(0, colon).chars().allMatch(Character::isDigit)) {
                            left = left.substring(colon + 1);
                            continue;
                        }
                        break;
                    }
                    int paren = left.indexOf('(');
                    if (paren > 0) {
                        int rp = left.indexOf(')', paren);
                        int sp = left.lastIndexOf(' ', paren);
                        if (sp > 0 && rp >= paren) {
                            String ret = left.substring(0, sp).trim();
                            String name = left.substring(sp + 1, paren).trim();
                            String argsRaw = left.substring(paren + 1, rp).trim();
                            StringBuilder desc = new StringBuilder("(");
                            if (!argsRaw.isEmpty()) {
                                for (String arg : argsRaw.split(",")) {
                                    desc.append(javaTypeToDesc(arg.trim()));
                                }
                            }
                            desc.append(')').append(javaTypeToDesc(ret));
                            mojMethods.computeIfAbsent(curMoj, k -> new ArrayList<>())
                                    .add(new String[]{name, desc.toString(), obfName});
                        }
                    } else {
                        int sp = left.lastIndexOf(' ');
                        if (sp > 0) {
                            String fname = left.substring(sp + 1).trim();
                            mojFields.computeIfAbsent(curMoj, k -> new HashMap<>()).put(fname, obfName);
                        }
                    }
                }
            }
        }

        try (ZipFile zf = new ZipFile(mcpZip.toFile())) {
            ZipEntry entry = zf.getEntry("config/joined.tsrg");
            try (BufferedReader br = new BufferedReader(new InputStreamReader(zf.getInputStream(entry), StandardCharsets.UTF_8))) {
                br.readLine();
                String curObf = null;
                String line;
                while ((line = br.readLine()) != null) {
                    if (line.isEmpty()) {
                        continue;
                    }
                    if (!line.startsWith("\t")) {
                        curObf = line.split(" ")[0];
                    } else if (!line.startsWith("\t\t") && curObf != null) {
                        String[] parts = line.substring(1).split(" ");
                        if (parts.length == 3) {
                            obfFieldToSrg.computeIfAbsent(curObf, k -> new HashMap<>()).put(parts[0], parts[1]);
                        } else if (parts.length == 4 && parts[1].startsWith("(")) {
                            obfMethodToSrg.computeIfAbsent(curObf, k -> new HashMap<>())
                                    .put(parts[0] + parts[1], parts[2]);
                        }
                    }
                }
            }
        }

        try (ZipFile zf = new ZipFile(intermediaryJar.toFile())) {
            ZipEntry entry = zf.getEntry("mappings/mappings.tiny");
            try (BufferedReader br = new BufferedReader(new InputStreamReader(zf.getInputStream(entry), StandardCharsets.UTF_8))) {
                br.readLine();
                String curObf = null;
                String line;
                while ((line = br.readLine()) != null) {
                    if (line.isEmpty()) {
                        continue;
                    }
                    if (line.startsWith("c\t")) {
                        String[] parts = line.split("\t");
                        if (parts.length >= 3) {
                            curObf = parts[1];
                            obfToInter.put(curObf, parts[2]);
                        }
                    } else if (line.startsWith("\tf\t") && curObf != null) {
                        String[] parts = line.split("\t");
                        if (parts.length >= 5) {
                            obfFieldToInter.computeIfAbsent(curObf, k -> new HashMap<>()).put(parts[3], parts[4]);
                        }
                    } else if (line.startsWith("\tm\t") && curObf != null) {
                        String[] parts = line.split("\t");
                        if (parts.length >= 5) {
                            obfMethodToInter.computeIfAbsent(curObf, k -> new HashMap<>())
                                    .put(parts[3] + parts[2], parts[4]);
                        }
                    }
                }
            }
        }

        // Index SRG -> Intermediary per Mojang class for client/server jar member comparison.
        for (Map.Entry<String, Map<String, String>> e : obfMethodToSrg.entrySet()) {
            String obfCls = e.getKey();
            String mojCls = obfToMoj.getOrDefault(obfCls, obfCls);
            Map<String, String> interMap = obfMethodToInter.getOrDefault(obfCls, Map.of());
            Map<String, String> out = srgMethodToInter.computeIfAbsent(mojCls, k -> new HashMap<>());
            for (Map.Entry<String, String> me : e.getValue().entrySet()) {
                String obfSig = me.getKey();
                int p = obfSig.indexOf('(');
                String obfName = obfSig.substring(0, p);
                String obfDesc = obfSig.substring(p);
                String mojDesc = remapDesc(obfDesc, obfToMoj);
                String srgName = me.getValue();
                String interName = interMap.get(obfSig);
                if (interName != null) {
                    out.put(srgName + mojDesc, interName);
                    if (srgName.startsWith("m_")) {
                        globalSrgMethodToInter.putIfAbsent(srgName + mojDesc, interName);
                    }
                }
            }
        }
        for (Map.Entry<String, Map<String, String>> e : obfFieldToSrg.entrySet()) {
            String obfCls = e.getKey();
            String mojCls = obfToMoj.getOrDefault(obfCls, obfCls);
            Map<String, String> interMap = obfFieldToInter.getOrDefault(obfCls, Map.of());
            Map<String, String> out = srgFieldToInter.computeIfAbsent(mojCls, k -> new HashMap<>());
            for (Map.Entry<String, String> fe : e.getValue().entrySet()) {
                out.put(fe.getValue(), interMap.getOrDefault(fe.getKey(), fe.getKey()));
            }
        }
    }

    private Map<String, Object> build(Rules rules, Path clientJar, Path serverJar) throws IOException {
        Map<String, ClassInfo> clientClasses = readJarClasses(clientJar);
        Map<String, ClassInfo> serverClasses = readJarClasses(serverJar);

        TreeSet<String> clientOnlyInterClasses = new TreeSet<>();
        TreeSet<String> clientOnlyMojClasses = new TreeSet<>();
        TreeSet<String> clientOnlyInterMethodSigs = new TreeSet<>();
        TreeSet<String> clientOnlyInterFields = new TreeSet<>();

        for (Map.Entry<String, ClassInfo> entry : clientClasses.entrySet()) {
            String moj = entry.getKey();
            if (!serverClasses.containsKey(moj)) {
                clientOnlyMojClasses.add(moj);
                clientOnlyInterClasses.add(mapMojClassToInter(moj));
                continue;
            }
            ClassInfo clientInfo = entry.getValue();
            ClassInfo serverInfo = serverClasses.get(moj);
            String interCls = mapMojClassToInter(moj);
            for (String mSig : clientInfo.methods) {
                if (!serverInfo.methods.contains(mSig)) {
                    int p = mSig.indexOf('(');
                    String srgName = mSig.substring(0, p);
                    String mojDesc = mSig.substring(p);
                    String interName = srgMethodToInter.getOrDefault(moj, Map.of()).get(mSig);
                    if (interName == null) {
                        interName = globalSrgMethodToInter.getOrDefault(mSig, srgName);
                    }
                    String interDesc = remapMojDescToInter(mojDesc);
                    clientOnlyInterMethodSigs.add(interCls + "#" + interName + interDesc);
                }
            }
            for (String fName : clientInfo.fields) {
                if (!serverInfo.fields.contains(fName)) {
                    String interName = srgFieldToInter.getOrDefault(moj, Map.of()).getOrDefault(fName, fName);
                    clientOnlyInterFields.add(interCls + "#" + interName);
                }
            }
        }

        TreeSet<String> sensitiveInterOwners = new TreeSet<>();
        TreeSet<String> sensitiveMojOwners = new TreeSet<>();
        for (String mojOwner : rules.sensitiveMojOwners) {
            sensitiveMojOwners.add(mojOwner);
            sensitiveInterOwners.add(mapMojClassToInter(mojOwner));
        }

        TreeSet<String> sensitiveInterMembers = new TreeSet<>();
        TreeSet<String> sensitiveMojMembers = new TreeSet<>();
        TreeSet<String> sensitiveSrgMembers = new TreeSet<>();
        TreeSet<String> sensitiveMethodStringTokens = new TreeSet<>();
        Map<String, List<String>> resolvedSummary = new TreeMap<>();

        for (String spec : rules.sensitiveMojMembers) {
            int hash = spec.indexOf('#');
            if (hash <= 0) {
                throw new IllegalArgumentException("Invalid sensitiveMojMembers entry: " + spec);
            }
            String mojCls = spec.substring(0, hash);
            String mojMember = spec.substring(hash + 1);
            String interCls = mapMojClassToInter(mojCls);
            sensitiveMojMembers.add(spec);

            String obfCls = mojToObf.get(mojCls);
            List<String> resolvedHere = new ArrayList<>();
            if (obfCls != null) {
                Map<String, String> mToSrg = obfMethodToSrg.getOrDefault(obfCls, Map.of());
                Map<String, String> mToInter = obfMethodToInter.getOrDefault(obfCls, Map.of());
                for (String[] row : mojMethods.getOrDefault(mojCls, List.of())) {
                    if (!mojMember.equals(row[0])) {
                        continue;
                    }
                    String mojDesc = row[1];
                    String obfName = row[2];
                    String obfDesc = remapDesc(mojDesc, mojToObf);
                    String obfSig = obfName + obfDesc;
                    String srgName = mToSrg.getOrDefault(obfSig, obfName);
                    String interName = mToInter.getOrDefault(obfSig, obfName);
                    sensitiveInterMembers.add(interCls + "#" + interName);
                    sensitiveSrgMembers.add(mojCls + "#" + srgName);
                    if (interName.startsWith("method_") || srgName.startsWith("m_")) {
                        sensitiveMethodStringTokens.add(interName);
                        if (srgName.startsWith("m_")) {
                            sensitiveMethodStringTokens.add(srgName);
                        }
                    }
                    resolvedHere.add(interCls + "#" + interName + " (srg=" + srgName + ")");
                }
                String obfField = mojFields.getOrDefault(mojCls, Map.of()).get(mojMember);
                if (obfField != null) {
                    String srgField = obfFieldToSrg.getOrDefault(obfCls, Map.of()).getOrDefault(obfField, obfField);
                    String interField = obfFieldToInter.getOrDefault(obfCls, Map.of()).getOrDefault(obfField, obfField);
                    sensitiveInterMembers.add(interCls + "#" + interField);
                    sensitiveSrgMembers.add(mojCls + "#" + srgField);
                    if (interField.startsWith("field_")) {
                        sensitiveMethodStringTokens.add(interField);
                    }
                    if (srgField.startsWith("f_")) {
                        sensitiveMethodStringTokens.add(srgField);
                    }
                    resolvedHere.add(interCls + "." + interField + " (srg=" + srgField + ")");
                }
            }
            if (resolvedHere.isEmpty()) {
                throw new IllegalStateException("Could not resolve sensitiveMojMembers entry in mappings: " + spec);
            }
            if (!GENERIC_SHORT_NAMES.contains(mojMember) && mojMember.length() >= 7) {
                sensitiveMethodStringTokens.add(mojMember);
            }
            resolvedSummary.put(spec, resolvedHere);
        }

        // Fail loudly if the client/server diff or key client classes look wrong.
        if (clientOnlyInterClasses.size() < 1000) {
            throw new IllegalStateException("Implausibly small client-only class set: " + clientOnlyInterClasses.size());
        }
        String mcInter = mapMojClassToInter("net/minecraft/client/Minecraft");
        String userInter = mapMojClassToInter("net/minecraft/client/User");
        String livingInter = mapMojClassToInter("net/minecraft/world/entity/LivingEntity");
        if (!clientOnlyInterClasses.contains(mcInter) || !clientOnlyInterClasses.contains(userInter)) {
            throw new IllegalStateException("Expected Minecraft/User in clientOnlyInterClasses: "
                    + mcInter + ", " + userInter);
        }
        if (clientOnlyInterClasses.contains(livingInter)) {
            throw new IllegalStateException("Common class LivingEntity wrongly marked client-only: " + livingInter);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("format", 1);
        out.put("clientOnlyPrefixes", rules.clientOnlyPrefixes);
        out.put("clientOnlyInterClasses", new ArrayList<>(clientOnlyInterClasses));
        out.put("clientOnlyMojClasses", new ArrayList<>(clientOnlyMojClasses));
        out.put("clientOnlyInterMethodSigs", new ArrayList<>(clientOnlyInterMethodSigs));
        out.put("clientOnlyInterFields", new ArrayList<>(clientOnlyInterFields));
        out.put("sensitiveInterOwners", new ArrayList<>(sensitiveInterOwners));
        out.put("sensitiveMojOwners", new ArrayList<>(sensitiveMojOwners));
        out.put("sensitiveInterMembers", new ArrayList<>(sensitiveInterMembers));
        out.put("sensitiveMojMembers", new ArrayList<>(sensitiveMojMembers));
        out.put("sensitiveSrgMembers", new ArrayList<>(sensitiveSrgMembers));
        out.put("sensitiveMethodStringTokens", new ArrayList<>(sensitiveMethodStringTokens));
        out.put("resolvedSensitiveMembers", resolvedSummary);
        return out;
    }

    private String mapMojClassToInter(String moj) {
        String obf = mojToObf.get(moj);
        if (obf != null) {
            return obfToInter.getOrDefault(obf, moj);
        }
        int dollar = moj.lastIndexOf('$');
        if (dollar > 0) {
            return mapMojClassToInter(moj.substring(0, dollar)) + moj.substring(dollar);
        }
        return moj;
    }

    private String remapMojDescToInter(String mojDesc) {
        StringBuilder out = new StringBuilder();
        int i = 0;
        while (i < mojDesc.length()) {
            char ch = mojDesc.charAt(i);
            if (ch == 'L') {
                int semi = mojDesc.indexOf(';', i);
                String cls = mojDesc.substring(i + 1, semi);
                out.append('L').append(mapMojClassToInter(cls)).append(';');
                i = semi + 1;
            } else {
                out.append(ch);
                i++;
            }
        }
        return out.toString();
    }

    private static String remapDesc(String desc, Map<String, String> classMap) {
        StringBuilder out = new StringBuilder();
        int i = 0;
        while (i < desc.length()) {
            char ch = desc.charAt(i);
            if (ch == 'L') {
                int semi = desc.indexOf(';', i);
                String cls = desc.substring(i + 1, semi);
                out.append('L').append(classMap.getOrDefault(cls, cls)).append(';');
                i = semi + 1;
            } else {
                out.append(ch);
                i++;
            }
        }
        return out.toString();
    }

    private static String javaTypeToDesc(String type) {
        int dims = 0;
        while (type.endsWith("[]")) {
            dims++;
            type = type.substring(0, type.length() - 2);
        }
        String base = PRIMITIVE_DESC.get(type);
        if (base == null) {
            base = "L" + type.replace('.', '/') + ";";
        }
        return "[".repeat(dims) + base;
    }

    private record ClassInfo(Set<String> methods, Set<String> fields) {}

    private static Map<String, ClassInfo> readJarClasses(Path jar) throws IOException {
        Map<String, ClassInfo> result = new TreeMap<>();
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
                    new ClassReader(is.readAllBytes()).accept(cn, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
                    Set<String> methods = new TreeSet<>();
                    if (cn.methods != null) {
                        for (MethodNode mn : cn.methods) {
                            methods.add(mn.name + mn.desc);
                        }
                    }
                    Set<String> fields = new TreeSet<>();
                    if (cn.fields != null) {
                        for (FieldNode fn : cn.fields) {
                            fields.add(fn.name);
                        }
                    }
                    result.put(cn.name, new ClassInfo(methods, fields));
                }
            }
        }
        return result;
    }
}
