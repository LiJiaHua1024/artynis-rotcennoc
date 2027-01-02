package io.github.lijiahua1024.rotcennoc.verifier;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Loads exact Fabric Intermediary to official Mojang mappings (full dot/slash class names,
 * simple {@code class_NNNN} names, {@code method_NNNNN} names, and {@code field_NNNNN} names)
 * from cached official ProGuard mappings and {@code intermediary-1.20.1-v2.jar}.
 *
 * <p>Applied only to the Fabric/Artynis ({@code actual}) trace during Artynis-vs-Forge parity
 * comparisons; real-Forge determinism and revert checks never enable it.
 */
final class IntermediaryClassNames {
    static final IntermediaryClassNames EMPTY = new IntermediaryClassNames(
            Map.of(), Map.of(), Map.of(), Map.of(), Map.of());

    private static final String MOJANG_CLIENT_REL =
            "forge-client/libraries/net/minecraft/client/1.20.1-20230612.114412/client-1.20.1-20230612.114412-mappings.txt";
    private static final String MOJANG_SERVER_REL =
            "forge-server/libraries/net/minecraft/server/1.20.1-20230612.114412/server-1.20.1-20230612.114412-mappings.txt";
    private static final String INTERMEDIARY_JAR_REL = "downloads/intermediary-1.20.1-v2.jar";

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

    private static final Pattern INTERMEDIARY_TOKEN = Pattern.compile(
            "(?<![A-Za-z0-9_])(?:net\\.minecraft\\.(?:[A-Za-z0-9_]+\\.)*class_\\d+(?:\\$class_\\d+)*)(?![A-Za-z0-9_])"
            + "|(?<![A-Za-z0-9_])L(net/minecraft/(?:[A-Za-z0-9_]+/)*class_\\d+(?:\\$class_\\d+)*);"
            + "|(?<![A-Za-z0-9_/])(?:net/minecraft/(?:[A-Za-z0-9_]+/)*class_\\d+(?:\\$class_\\d+)*)(?![A-Za-z0-9_])"
            + "|(?<![A-Za-z0-9_])(?:class_\\d+(?:\\$class_\\d+)*)(?![A-Za-z0-9_])"
            + "|(?<![A-Za-z0-9_])(?:method_\\d+)(?![A-Za-z0-9_])"
            + "|(?<![A-Za-z0-9_])(?:field_\\d+)(?![A-Za-z0-9_])"
    );

    private static final Map<String, IntermediaryClassNames> CACHE = new ConcurrentHashMap<>();

    private final Map<String, String> fullDot;
    private final Map<String, String> fullSlash;
    private final Map<String, String> simpleClass;
    private final Map<String, String> methods;
    private final Map<String, String> fields;

    private IntermediaryClassNames(
            Map<String, String> fullDot,
            Map<String, String> fullSlash,
            Map<String, String> simpleClass,
            Map<String, String> methods,
            Map<String, String> fields
    ) {
        this.fullDot = Collections.unmodifiableMap(new HashMap<>(fullDot));
        this.fullSlash = Collections.unmodifiableMap(new HashMap<>(fullSlash));
        this.simpleClass = Collections.unmodifiableMap(new HashMap<>(simpleClass));
        this.methods = Collections.unmodifiableMap(new HashMap<>(methods));
        this.fields = Collections.unmodifiableMap(new HashMap<>(fields));
    }

    static IntermediaryClassNames of(
            Map<String, String> fullDot,
            Map<String, String> methods,
            Map<String, String> fields
    ) {
        Map<String, String> dot = new HashMap<>();
        Map<String, String> slash = new HashMap<>();
        Map<String, String> simple = new HashMap<>();
        if (fullDot != null) {
            for (Map.Entry<String, String> e : fullDot.entrySet()) {
                String interDot = e.getKey();
                String mojDot = e.getValue();
                if (interDot == null || mojDot == null) {
                    continue;
                }
                String interSlash = interDot.replace('.', '/');
                String mojSlash = mojDot.replace('.', '/');
                registerClassMapping(interSlash, mojSlash, dot, slash, simple);
            }
        }
        return new IntermediaryClassNames(
                dot,
                slash,
                simple,
                methods == null ? Map.of() : methods,
                fields == null ? Map.of() : fields
        );
    }

    boolean isEmpty() {
        return fullDot.isEmpty() && fullSlash.isEmpty() && simpleClass.isEmpty()
                && methods.isEmpty() && fields.isEmpty();
    }

    Map<String, String> fullDotMap() {
        return fullDot;
    }

    Map<String, String> simpleClassMap() {
        return simpleClass;
    }

    Map<String, String> methodMap() {
        return methods;
    }

    Map<String, String> fieldMap() {
        return fields;
    }

    static IntermediaryClassNames loadDefaultRequired() throws IOException {
        IntermediaryClassNames loaded = loadDefault();
        if (loaded.isEmpty()) {
            throw new IOException("Intermediary->Mojang remapping was requested (-Drotcennoc.remapIntermediary=true) "
                    + "but cached official ProGuard mappings or intermediary-1.20.1-v2.jar were not found");
        }
        return loaded;
    }

    static IntermediaryClassNames loadDefault() {
        String mojProp = System.getProperty("rotcennoc.mojangMappings", "").trim();
        String interProp = System.getProperty("rotcennoc.intermediaryJar", "").trim();
        if (!mojProp.isEmpty() && !interProp.isEmpty()) {
            Path moj = Path.of(mojProp);
            Path inter = Path.of(interProp);
            if (Files.isRegularFile(moj) && Files.isRegularFile(inter)) {
                return loadCached(List.of(moj), inter);
            }
        }

        String cacheProp = System.getProperty("rotcennoc.cacheDir", "").trim();
        String rootProp = System.getProperty("rotcennoc.root", "").trim();
        List<Path> cacheCandidates = List.of(
                cacheProp.isEmpty() ? Path.of(".cache") : Path.of(cacheProp),
                rootProp.isEmpty() ? Path.of(".cache") : Path.of(rootProp).resolve(".cache"),
                Path.of(".cache"),
                Path.of("..").resolve(".cache")
        );
        for (Path cacheDir : cacheCandidates) {
            Path inter = cacheDir.resolve(INTERMEDIARY_JAR_REL);
            if (!Files.isRegularFile(inter)) {
                continue;
            }
            List<Path> mojFiles = new ArrayList<>(2);
            Path mojClient = cacheDir.resolve(MOJANG_CLIENT_REL);
            if (Files.isRegularFile(mojClient)) {
                mojFiles.add(mojClient);
            }
            Path mojServer = cacheDir.resolve(MOJANG_SERVER_REL);
            if (Files.isRegularFile(mojServer)) {
                mojFiles.add(mojServer);
            }
            if (!mojFiles.isEmpty()) {
                return loadCached(mojFiles, inter);
            }
        }
        return EMPTY;
    }

    private static IntermediaryClassNames loadCached(List<Path> mojangMappings, Path intermediaryJar) {
        StringBuilder key = new StringBuilder();
        for (Path p : mojangMappings) {
            key.append(p.toAbsolutePath().normalize()).append('|');
        }
        key.append(intermediaryJar.toAbsolutePath().normalize());
        return CACHE.computeIfAbsent(key.toString(), k -> {
            try {
                return loadFromFiles(mojangMappings, intermediaryJar);
            } catch (IOException e) {
                throw new IllegalStateException("Failed to load Intermediary->Mojang mappings (" + k + ")", e);
            }
        });
    }

    static IntermediaryClassNames loadFromFiles(Path mojangMappings, Path intermediaryJar) throws IOException {
        return loadFromFiles(List.of(mojangMappings), intermediaryJar);
    }

    static IntermediaryClassNames loadFromFiles(List<Path> mojangMappingsFiles, Path intermediaryJar)
            throws IOException {
        Map<String, String> mojToObf = new HashMap<>(8192);
        Map<String, String> obfToMoj = new HashMap<>(8192);
        List<List<String>> allLines = new ArrayList<>(mojangMappingsFiles.size());

        // Pass 1: collect all class mappings so member descriptors can be remapped to obf names.
        for (Path mojangFile : mojangMappingsFiles) {
            List<String> lines = Files.readAllLines(mojangFile, StandardCharsets.UTF_8);
            allLines.add(lines);
            for (String raw : lines) {
                if (raw.isEmpty() || raw.charAt(0) == '#' || Character.isWhitespace(raw.charAt(0))) {
                    continue;
                }
                int arrow = raw.indexOf(" -> ");
                if (arrow <= 0) {
                    continue;
                }
                String mojSlash = raw.substring(0, arrow).trim().replace('.', '/');
                String right = raw.substring(arrow + 4).trim();
                if (right.endsWith(":")) {
                    right = right.substring(0, right.length() - 1).trim();
                }
                String obfSlash = right.replace('.', '/');
                mojToObf.putIfAbsent(mojSlash, obfSlash);
                obfToMoj.putIfAbsent(obfSlash, mojSlash);
            }
        }

        // Pass 2: collect field and method mappings per obf class.
        Map<String, Map<String, String>> obfMethodToMoj = new HashMap<>(8192);
        Map<String, Map<String, String>> obfFieldDescToMoj = new HashMap<>(8192);
        Map<String, Map<String, String>> obfFieldNameToMoj = new HashMap<>(8192);
        for (List<String> lines : allLines) {
            String curObf = null;
            for (String raw : lines) {
                if (raw.isEmpty() || raw.charAt(0) == '#') {
                    continue;
                }
                if (!Character.isWhitespace(raw.charAt(0))) {
                    int arrow = raw.indexOf(" -> ");
                    if (arrow > 0) {
                        String right = raw.substring(arrow + 4).trim();
                        if (right.endsWith(":")) {
                            right = right.substring(0, right.length() - 1).trim();
                        }
                        curObf = right.replace('.', '/');
                    } else {
                        curObf = null;
                    }
                    continue;
                }
                if (curObf == null) {
                    continue;
                }
                String body = raw.trim();
                int arrow = body.indexOf(" -> ");
                if (arrow <= 0) {
                    continue;
                }
                String left = stripLineNumbers(body.substring(0, arrow).trim());
                String obfName = body.substring(arrow + 4).trim();
                int paren = left.indexOf('(');
                if (paren > 0) {
                    int rp = left.indexOf(')', paren);
                    int sp = left.lastIndexOf(' ', paren);
                    if (sp <= 0 || rp < paren) {
                        continue;
                    }
                    String retType = left.substring(0, sp).trim();
                    String mojName = left.substring(sp + 1, paren).trim();
                    if ("<init>".equals(mojName) || "<clinit>".equals(mojName)) {
                        continue;
                    }
                    String argsRaw = left.substring(paren + 1, rp).trim();
                    StringBuilder obfDesc = new StringBuilder("(");
                    if (!argsRaw.isEmpty()) {
                        for (String arg : argsRaw.split(",")) {
                            obfDesc.append(javaTypeToObfDesc(arg.trim(), mojToObf));
                        }
                    }
                    obfDesc.append(')').append(javaTypeToObfDesc(retType, mojToObf));
                    obfMethodToMoj.computeIfAbsent(curObf, k -> new HashMap<>())
                            .putIfAbsent(obfName + obfDesc, mojName);
                } else {
                    int sp = left.lastIndexOf(' ');
                    if (sp <= 0) {
                        continue;
                    }
                    String fieldType = left.substring(0, sp).trim();
                    String mojName = left.substring(sp + 1).trim();
                    String obfFieldDesc = javaTypeToObfDesc(fieldType, mojToObf);
                    obfFieldDescToMoj.computeIfAbsent(curObf, k -> new HashMap<>())
                            .putIfAbsent(obfName + ":" + obfFieldDesc, mojName);
                    obfFieldNameToMoj.computeIfAbsent(curObf, k -> new HashMap<>())
                            .putIfAbsent(obfName, mojName);
                }
            }
        }

        // Pass 3: cross-index with Fabric intermediary Tiny v2.
        Map<String, String> fullDot = new HashMap<>(8192);
        Map<String, String> fullSlash = new HashMap<>(8192);
        Map<String, String> simpleClass = new HashMap<>(8192);
        Map<String, String> methodMap = new HashMap<>(32768);
        Map<String, String> fieldMap = new HashMap<>(32768);

        try (ZipFile zf = new ZipFile(intermediaryJar.toFile())) {
            ZipEntry entry = zf.getEntry("mappings/mappings.tiny");
            if (entry == null) {
                throw new IOException("Missing mappings/mappings.tiny in " + intermediaryJar);
            }
            try (BufferedReader br = new BufferedReader(
                    new InputStreamReader(zf.getInputStream(entry), StandardCharsets.UTF_8))) {
                String curObf = null;
                String line;
                while ((line = br.readLine()) != null) {
                    if (line.isEmpty()) {
                        continue;
                    }
                    if (line.startsWith("c\t")) {
                        String[] parts = line.split("\t");
                        if (parts.length < 3) {
                            curObf = null;
                            continue;
                        }
                        curObf = parts[1];
                        String interSlash = parts[2];
                        String mojSlash = obfToMoj.get(curObf);
                        if (mojSlash != null) {
                            registerClassMapping(interSlash, mojSlash, fullDot, fullSlash, simpleClass);
                        }
                    } else if (line.startsWith("\tf\t") && curObf != null) {
                        String[] parts = line.split("\t");
                        if (parts.length < 5) {
                            continue;
                        }
                        String obfDesc = parts[2];
                        String obfName = parts[3];
                        String interName = parts[4];
                        if (!interName.startsWith("field_")) {
                            continue;
                        }
                        String mojField = obfFieldDescToMoj.getOrDefault(curObf, Map.of()).get(obfName + ":" + obfDesc);
                        if (mojField == null) {
                            mojField = obfFieldNameToMoj.getOrDefault(curObf, Map.of()).get(obfName);
                        }
                        if (mojField != null && !mojField.equals(interName)) {
                            fieldMap.putIfAbsent(interName, mojField);
                        }
                    } else if (line.startsWith("\tm\t") && curObf != null) {
                        String[] parts = line.split("\t");
                        if (parts.length < 5) {
                            continue;
                        }
                        String obfDesc = parts[2];
                        String obfName = parts[3];
                        String interName = parts[4];
                        if (!interName.startsWith("method_")) {
                            continue;
                        }
                        String mojMethod = obfMethodToMoj.getOrDefault(curObf, Map.of()).get(obfName + obfDesc);
                        if (mojMethod != null && !mojMethod.equals(interName)) {
                            methodMap.putIfAbsent(interName, mojMethod);
                        }
                    }
                }
            }
        }
        return new IntermediaryClassNames(fullDot, fullSlash, simpleClass, methodMap, fieldMap);
    }

    private static void registerClassMapping(
            String interSlash,
            String mojSlash,
            Map<String, String> fullDot,
            Map<String, String> fullSlash,
            Map<String, String> simpleClass
    ) {
        if (!mojSlash.equals(interSlash)) {
            fullSlash.put(interSlash, mojSlash);
            fullDot.put(interSlash.replace('/', '.'), mojSlash.replace('/', '.'));
        }
        String interSimple = afterLast(interSlash, '/');
        String mojSimple = afterLast(mojSlash, '/');
        if (interSimple.contains("class_") && !mojSimple.equals(interSimple)) {
            simpleClass.putIfAbsent(interSimple, mojSimple);
            int interDollar = interSimple.lastIndexOf('$');
            int mojDollar = mojSimple.lastIndexOf('$');
            if (interDollar >= 0 && mojDollar >= 0) {
                String interLeaf = interSimple.substring(interDollar + 1);
                String mojLeaf = mojSimple.substring(mojDollar + 1);
                if (interLeaf.startsWith("class_") && !mojLeaf.isEmpty() && !mojLeaf.equals(interLeaf)) {
                    simpleClass.putIfAbsent(interLeaf, mojLeaf);
                }
            }
        }
    }

    private static String afterLast(String s, char sep) {
        int idx = s.lastIndexOf(sep);
        return idx >= 0 ? s.substring(idx + 1) : s;
    }

    private static String stripLineNumbers(String left) {
        String s = left;
        while (true) {
            int colon = s.indexOf(':');
            int space = s.indexOf(' ');
            if (colon > 0 && (space < 0 || colon < space)
                    && isAllDigits(s, 0, colon)) {
                s = s.substring(colon + 1);
                continue;
            }
            return s;
        }
    }

    private static boolean isAllDigits(String s, int start, int end) {
        if (start >= end) {
            return false;
        }
        for (int i = start; i < end; i++) {
            if (!Character.isDigit(s.charAt(i))) {
                return false;
            }
        }
        return true;
    }

    private static String javaTypeToObfDesc(String javaType, Map<String, String> mojToObf) {
        int dims = 0;
        String base = javaType;
        while (base.endsWith("[]")) {
            dims++;
            base = base.substring(0, base.length() - 2).trim();
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < dims; i++) {
            sb.append('[');
        }
        String prim = PRIMITIVE_DESC.get(base);
        if (prim != null) {
            sb.append(prim);
        } else {
            String mojSlash = base.replace('.', '/');
            String obfSlash = mojToObf.getOrDefault(mojSlash, mojSlash);
            sb.append('L').append(obfSlash).append(';');
        }
        return sb.toString();
    }

    /**
     * Rewrites all Fabric Intermediary class, method, and field names appearing in {@code text}
     * (dot-qualified, slash-qualified, JVM descriptor {@code L...;}, simple {@code class_NNNN},
     * {@code method_NNNNN}, and {@code field_NNNNN}) into official Mojang names.
     */
    String remapText(String text) {
        if (text == null || text.isEmpty() || isEmpty()) {
            return text;
        }
        if (!text.contains("class_") && !text.contains("method_") && !text.contains("field_")) {
            return text;
        }
        Matcher m = INTERMEDIARY_TOKEN.matcher(text);
        if (!m.find()) {
            return text;
        }
        StringBuilder out = new StringBuilder(text.length() + 32);
        do {
            String replacement = resolveToken(m);
            m.appendReplacement(out, Matcher.quoteReplacement(replacement));
        } while (m.find());
        m.appendTail(out);
        return out.toString();
    }

    private String resolveToken(Matcher m) {
        String descInner = m.group(1);
        if (descInner != null) {
            String mapped = resolveFullSlash(descInner);
            return mapped != null ? ("L" + mapped + ";") : m.group(0);
        }
        String token = m.group(0);
        if (token.startsWith("net.minecraft.")) {
            String mapped = resolveFullDot(token);
            return mapped != null ? mapped : token;
        }
        if (token.startsWith("net/minecraft/")) {
            String mapped = resolveFullSlash(token);
            return mapped != null ? mapped : token;
        }
        if (token.startsWith("class_")) {
            String mapped = resolveSimpleClass(token);
            return mapped != null ? mapped : token;
        }
        if (token.startsWith("method_")) {
            return methods.getOrDefault(token, token);
        }
        if (token.startsWith("field_")) {
            return fields.getOrDefault(token, token);
        }
        return token;
    }

    private String resolveFullDot(String token) {
        String exact = fullDot.get(token);
        if (exact != null) {
            return exact;
        }
        return resolveSegmented(token, fullDot);
    }

    private String resolveFullSlash(String token) {
        String exact = fullSlash.get(token);
        if (exact != null) {
            return exact;
        }
        return resolveSegmented(token, fullSlash);
    }

    private String resolveSimpleClass(String token) {
        String exact = simpleClass.get(token);
        if (exact != null) {
            return exact;
        }
        if (!token.contains("$")) {
            return null;
        }
        String[] parts = token.split("\\$", -1);
        boolean changed = false;
        for (int i = 0; i < parts.length; i++) {
            String mapped = simpleClass.get(parts[i]);
            if (mapped != null) {
                parts[i] = mapped;
                changed = true;
            }
        }
        return changed ? String.join("$", parts) : null;
    }

    private String resolveSegmented(String token, Map<String, String> exactMap) {
        int split = token.length();
        while (true) {
            int dollar = token.lastIndexOf('$', split - 1);
            if (dollar <= 0 || dollar + 1 >= split) {
                return null;
            }
            String prefix = token.substring(0, dollar);
            String mappedPrefix = exactMap.get(prefix);
            if (mappedPrefix != null) {
                String suffix = token.substring(dollar + 1);
                String mappedSuffix = resolveSimpleClass(suffix);
                return mappedPrefix + "$" + (mappedSuffix != null ? mappedSuffix : suffix);
            }
            split = dollar;
        }
    }
}
