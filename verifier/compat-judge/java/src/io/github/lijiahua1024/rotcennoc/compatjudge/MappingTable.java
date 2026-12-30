package io.github.lijiahua1024.rotcennoc.compatjudge;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.ClassNode;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Shared Mojang <-> SRG <-> Intermediary mapping table built directly from the cached official
 * mapping files (no dependency on kernel/, D15).
 */
final class MappingTable {
    private static final Map<String, String> PRIMITIVE_DESC = Map.of(
            "void", "V", "boolean", "Z", "byte", "B", "char", "C",
            "short", "S", "int", "I", "long", "J", "float", "F", "double", "D"
    );

    final Map<String, String> mojToObf = new HashMap<>();
    final Map<String, String> obfToMoj = new HashMap<>();
    final Map<String, String> obfToInter = new HashMap<>();
    final Map<String, String> interToMoj = new HashMap<>();
    final Map<String, List<String[]>> mojMethods = new HashMap<>();
    final Map<String, Map<String, String>> mojFields = new HashMap<>();
    final Map<String, Map<String, String>> obfMethodToSrg = new HashMap<>();
    final Map<String, Map<String, String>> obfMethodToInter = new HashMap<>();
    final Map<String, Map<String, String>> obfFieldToSrg = new HashMap<>();
    final Map<String, Map<String, String>> obfFieldToInter = new HashMap<>();
    // mojCls -> (srgName + mojDesc) -> interName
    final Map<String, Map<String, String>> srgMethodToInter = new HashMap<>();
    // fallback global index: (srgName + mojDesc) -> interName (for SRG m_xxxxx_ names across hierarchy)
    final Map<String, String> globalSrgMethodToInter = new HashMap<>();
    // mojCls -> (srgName + mojDesc) -> mojMethodName
    final Map<String, Map<String, String>> srgMethodToMojName = new HashMap<>();
    final Map<String, String> globalSrgMethodToMojName = new HashMap<>();
    // interCls -> (interName + interDesc) -> mojName + mojDesc
    final Map<String, Map<String, String>> interMethodToMoj = new HashMap<>();
    // interCls -> (interName + interDesc) -> srgName + mojDesc
    final Map<String, Map<String, String>> interMethodToSrg = new HashMap<>();
    // mojCls -> srgField -> interField
    final Map<String, Map<String, String>> srgFieldToInter = new HashMap<>();
    // class hierarchy in Mojang and Intermediary internal names
    final Map<String, List<String>> mojParents = new HashMap<>();
    final Map<String, List<String>> interParents = new HashMap<>();

    static MappingTable load(Path mojangMap, Path mcpZip, Path intermediaryJar) throws IOException {
        MappingTable t = new MappingTable();
        t.readMojangMap(mojangMap);
        t.readTsrg(mcpZip);
        t.readIntermediary(intermediaryJar);
        t.buildCrossIndexes();
        return t;
    }

    private void readMojangMap(Path mojangMap) throws IOException {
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
                            mojFields.computeIfAbsent(curMoj, k -> new HashMap<>())
                                    .put(left.substring(sp + 1).trim(), obfName);
                        }
                    }
                }
            }
        }
    }

    private void readTsrg(Path mcpZip) throws IOException {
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
    }

    private void readIntermediary(Path intermediaryJar) throws IOException {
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
    }

    private void buildCrossIndexes() {
        for (Map.Entry<String, String> e : obfToMoj.entrySet()) {
            String inter = obfToInter.getOrDefault(e.getKey(), e.getValue());
            interToMoj.put(inter, e.getValue());
        }
        // Build obf -> mojName lookup per obf class
        Map<String, Map<String, String>> obfMethodToMojName = new HashMap<>();
        for (Map.Entry<String, List<String[]>> e : mojMethods.entrySet()) {
            String obfCls = mojToObf.get(e.getKey());
            if (obfCls == null) {
                continue;
            }
            Map<String, String> m = obfMethodToMojName.computeIfAbsent(obfCls, k -> new HashMap<>());
            for (String[] row : e.getValue()) {
                String obfDesc = remapDesc(row[1], mojToObf);
                m.put(row[2] + obfDesc, row[0]);
            }
        }
        for (Map.Entry<String, Map<String, String>> e : obfMethodToSrg.entrySet()) {
            String obfCls = e.getKey();
            String mojCls = obfToMoj.getOrDefault(obfCls, obfCls);
            String interCls = mapMojClassToInter(mojCls);
            Map<String, String> interMap = obfMethodToInter.getOrDefault(obfCls, Map.of());
            Map<String, String> mojNameMap = obfMethodToMojName.getOrDefault(obfCls, Map.of());
            Map<String, String> sToI = srgMethodToInter.computeIfAbsent(mojCls, k -> new HashMap<>());
            Map<String, String> sToM = srgMethodToMojName.computeIfAbsent(mojCls, k -> new HashMap<>());
            Map<String, String> iToM = interMethodToMoj.computeIfAbsent(interCls, k -> new HashMap<>());
            Map<String, String> iToS = interMethodToSrg.computeIfAbsent(interCls, k -> new HashMap<>());
            for (Map.Entry<String, String> me : e.getValue().entrySet()) {
                String obfSig = me.getKey();
                int p = obfSig.indexOf('(');
                String obfName = obfSig.substring(0, p);
                String obfDesc = obfSig.substring(p);
                String mojDesc = remapDesc(obfDesc, obfToMoj);
                String interDesc = remapMojDescToInter(mojDesc);
                String srgName = me.getValue();
                String interName = interMap.get(obfSig);
                String mojName = mojNameMap.get(obfSig);
                if (interName != null) {
                    sToI.put(srgName + mojDesc, interName);
                    if (srgName.startsWith("m_")) {
                        globalSrgMethodToInter.putIfAbsent(srgName + mojDesc, interName);
                    }
                    iToS.put(interName + interDesc, srgName + mojDesc);
                    if (mojName != null) {
                        iToM.put(interName + interDesc, mojName + mojDesc);
                    }
                }
                if (mojName != null) {
                    sToM.put(srgName + mojDesc, mojName);
                    if (srgName.startsWith("m_")) {
                        globalSrgMethodToMojName.putIfAbsent(srgName + mojDesc, mojName);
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

    void loadHierarchyFromSrgJar(Path jar) throws IOException {
        try (ZipFile zf = new ZipFile(jar.toFile())) {
            Enumeration<? extends ZipEntry> en = zf.entries();
            while (en.hasMoreElements()) {
                ZipEntry ze = en.nextElement();
                if (ze.isDirectory() || !ze.getName().endsWith(".class")) {
                    continue;
                }
                try (InputStream is = zf.getInputStream(ze)) {
                    ClassNode cn = new ClassNode();
                    new ClassReader(is.readAllBytes()).accept(cn,
                            ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
                    List<String> mParents = new ArrayList<>();
                    List<String> iParents = new ArrayList<>();
                    if (cn.superName != null && !"java/lang/Object".equals(cn.superName)) {
                        mParents.add(cn.superName);
                        iParents.add(mapMojClassToInter(cn.superName));
                    }
                    if (cn.interfaces != null) {
                        for (String iface : cn.interfaces) {
                            mParents.add(iface);
                            iParents.add(mapMojClassToInter(iface));
                        }
                    }
                    mojParents.putIfAbsent(cn.name, mParents);
                    interParents.putIfAbsent(mapMojClassToInter(cn.name), iParents);
                }
            }
        }
    }

    String mapMojClassToInter(String moj) {
        if (moj == null || moj.isEmpty()) {
            return moj;
        }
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

    String mapInterClassToMoj(String inter) {
        if (inter == null || inter.isEmpty()) {
            return inter;
        }
        String direct = interToMoj.get(inter);
        if (direct != null) {
            return direct;
        }
        int dollar = inter.lastIndexOf('$');
        if (dollar > 0) {
            return mapInterClassToMoj(inter.substring(0, dollar)) + inter.substring(dollar);
        }
        return inter;
    }

    String mapSrgMethodToInter(String mojOwner, String srgName, String mojDesc) {
        if (srgName.startsWith("<")) {
            return srgName;
        }
        String key = srgName + mojDesc;
        Deque<String> queue = new ArrayDeque<>();
        Set<String> seen = new HashSet<>();
        queue.add(mojOwner);
        seen.add(mojOwner);
        while (!queue.isEmpty()) {
            String cur = queue.poll();
            String mapped = srgMethodToInter.getOrDefault(cur, Map.of()).get(key);
            if (mapped != null) {
                return mapped;
            }
            for (String p : mojParents.getOrDefault(cur, List.of())) {
                if (seen.add(p)) {
                    queue.add(p);
                }
            }
        }
        String global = globalSrgMethodToInter.get(key);
        return global != null ? global : srgName;
    }

    String mapSrgMethodToMojName(String mojOwner, String srgName, String mojDesc) {
        String key = srgName + mojDesc;
        Deque<String> queue = new ArrayDeque<>();
        Set<String> seen = new HashSet<>();
        queue.add(mojOwner);
        seen.add(mojOwner);
        while (!queue.isEmpty()) {
            String cur = queue.poll();
            String mapped = srgMethodToMojName.getOrDefault(cur, Map.of()).get(key);
            if (mapped != null) {
                return mapped;
            }
            for (String p : mojParents.getOrDefault(cur, List.of())) {
                if (seen.add(p)) {
                    queue.add(p);
                }
            }
        }
        String global = globalSrgMethodToMojName.get(key);
        return global != null ? global : srgName;
    }

    String mapInterMethodToMojSig(String interOwner, String interName, String interDesc) {
        String key = interName + interDesc;
        Deque<String> queue = new ArrayDeque<>();
        Set<String> seen = new HashSet<>();
        queue.add(interOwner);
        seen.add(interOwner);
        while (!queue.isEmpty()) {
            String cur = queue.poll();
            String mapped = interMethodToMoj.getOrDefault(cur, Map.of()).get(key);
            if (mapped != null) {
                return mapped;
            }
            for (String p : interParents.getOrDefault(cur, List.of())) {
                if (seen.add(p)) {
                    queue.add(p);
                }
            }
        }
        return interName + remapInterDescToMoj(interDesc);
    }

    String mapInterMethodToSrgSig(String interOwner, String interName, String interDesc) {
        String key = interName + interDesc;
        Deque<String> queue = new ArrayDeque<>();
        Set<String> seen = new HashSet<>();
        queue.add(interOwner);
        seen.add(interOwner);
        while (!queue.isEmpty()) {
            String cur = queue.poll();
            String mapped = interMethodToSrg.getOrDefault(cur, Map.of()).get(key);
            if (mapped != null) {
                return mapped;
            }
            for (String p : interParents.getOrDefault(cur, List.of())) {
                if (seen.add(p)) {
                    queue.add(p);
                }
            }
        }
        return interName + remapInterDescToMoj(interDesc);
    }

    boolean isInterSubtype(String candidate, String ancestor) {
        if (candidate == null || ancestor == null) {
            return false;
        }
        if (candidate.equals(ancestor)) {
            return true;
        }
        Deque<String> queue = new ArrayDeque<>();
        Set<String> seen = new HashSet<>();
        queue.add(candidate);
        seen.add(candidate);
        while (!queue.isEmpty()) {
            String cur = queue.poll();
            for (String p : interParents.getOrDefault(cur, List.of())) {
                if (p.equals(ancestor)) {
                    return true;
                }
                if (seen.add(p)) {
                    queue.add(p);
                }
            }
        }
        return false;
    }

    String remapMojDescToInter(String mojDesc) {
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

    String remapInterDescToMoj(String interDesc) {
        StringBuilder out = new StringBuilder();
        int i = 0;
        while (i < interDesc.length()) {
            char ch = interDesc.charAt(i);
            if (ch == 'L') {
                int semi = interDesc.indexOf(';', i);
                String cls = interDesc.substring(i + 1, semi);
                out.append('L').append(mapInterClassToMoj(cls)).append(';');
                i = semi + 1;
            } else {
                out.append(ch);
                i++;
            }
        }
        return out.toString();
    }

    static String remapDesc(String desc, Map<String, String> classMap) {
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

    static String javaTypeToDesc(String type) {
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
}
