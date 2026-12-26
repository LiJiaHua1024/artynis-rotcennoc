import org.objectweb.asm.*;
import org.objectweb.asm.commons.ClassRemapper;
import org.objectweb.asm.commons.Remapper;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.jar.*;
import java.util.regex.*;
import java.util.zip.*;

/**
 * Fast 3-second offline builder for pilot-forge-oracle.jar against true Forge 47.4.32:
 * 1. Remaps Forge patched + vanilla SRG jars to Mojang Official names for javac compilation.
 * 2. Compiles PilotOracleMod.java + PilotClientOracle.java with JDK 17 javac.
 * 3. Remaps compiled classes from Mojang Official -> SRG and packages pilot-forge-oracle.jar.
 */
public class BuildForgeOracle {
    static final Path ROOT = Paths.get("e:\\artynis-rotcennoc");
    static final Path CACHE = ROOT.resolve("pilot\\.cache");
    static final Path MOJANG_MAP = CACHE.resolve("forge-client\\libraries\\net\\minecraft\\client\\1.20.1-20230612.114412\\client-1.20.1-20230612.114412-mappings.txt");
    static final Path MCP_ZIP = CACHE.resolve("downloads\\mcp_config-1.20.1-20230612.114412.zip");
    static final Path FORGE_CLIENT_JAR = CACHE.resolve("forge-client\\libraries\\net\\minecraftforge\\forge\\1.20.1-47.4.32\\forge-1.20.1-47.4.32-client.jar");
    static final Path VANILLA_SRG_JAR = CACHE.resolve("forge-client\\libraries\\net\\minecraft\\client\\1.20.1-20230612.114412\\client-1.20.1-20230612.114412-srg.jar");
    static final Path FORGE_UNIVERSAL_JAR = CACHE.resolve("forge-client\\libraries\\net\\minecraftforge\\forge\\1.20.1-47.4.32\\forge-1.20.1-47.4.32-universal.jar");
    static final Path COMPILE_MC_JAR = CACHE.resolve("forge-47.4.32-mojmap-compile.jar");
    static final Path ORACLE_DIR = ROOT.resolve("pilot\\forge-oracle");
    static final Path OUT_JAR = ORACLE_DIR.resolve("build\\libs\\pilot-forge-oracle.jar");

    // Mojang proguard line patterns:
    //   123:456:retType methodName(args) -> obfName
    //   fieldType fieldName -> obfName
    static final Pattern FIELD_LINE = Pattern.compile("^\\s{4}(\\S+)\\s+(\\S+)\\s+->\\s+(\\S+)$");
    static final Pattern METHOD_LINE = Pattern.compile("^\\s{4}(?:\\d+:\\d+:)?(\\S+)\\s+(\\S+)\\(([^)]*)\\)\\s+->\\s+(\\S+)$");

    static class SrgMojMapper {
        Map<String, String> obfToMojClass = new HashMap<>();
        Map<String, String> mojToObfClass = new HashMap<>();
        // Keyed by obfClass: obfField -> mojField; (obfMethod + obfDesc) -> mojMethod
        Map<String, Map<String, String>> obfFieldToMoj = new HashMap<>();
        Map<String, Map<String, String>> obfMethodToMoj = new HashMap<>();
        // Keyed by obfClass: obfField -> srgField; (obfMethod + obfDesc) -> srgMethod
        Map<String, Map<String, String>> obfFieldToSrg = new HashMap<>();
        Map<String, Map<String, String>> obfMethodToSrg = new HashMap<>();

        // Direct Mojang class keyed: srg -> moj and moj -> srg
        Map<String, Map<String, String>> srgFieldToMoj = new HashMap<>();
        Map<String, Map<String, String>> mojFieldToSrg = new HashMap<>();
        Map<String, Map<String, String>> srgMethodToMoj = new HashMap<>();
        Map<String, Map<String, String>> mojMethodToSrg = new HashMap<>();
        Map<String, List<String>> parents = new HashMap<>();

        void load() throws IOException {
            // Pass 1: class names from ProGuard
            try (BufferedReader br = Files.newBufferedReader(MOJANG_MAP, StandardCharsets.UTF_8)) {
                String line;
                while ((line = br.readLine()) != null) {
                    if (line.isEmpty() || line.startsWith("#") || Character.isWhitespace(line.charAt(0))) continue;
                    int arrow = line.indexOf(" -> ");
                    if (arrow < 0 || !line.endsWith(":")) continue;
                    String moj = line.substring(0, arrow).trim().replace('.', '/');
                    String obf = line.substring(arrow + 4, line.length() - 1).trim().replace('.', '/');
                    obfToMojClass.put(obf, moj);
                    mojToObfClass.put(moj, obf);
                }
            }
            // Pass 2: members from ProGuard
            try (BufferedReader br = Files.newBufferedReader(MOJANG_MAP, StandardCharsets.UTF_8)) {
                String line;
                String curObf = null;
                while ((line = br.readLine()) != null) {
                    if (line.isEmpty() || line.startsWith("#")) continue;
                    if (!Character.isWhitespace(line.charAt(0))) {
                        int arrow = line.indexOf(" -> ");
                        if (arrow >= 0 && line.endsWith(":")) {
                            curObf = line.substring(arrow + 4, line.length() - 1).trim().replace('.', '/');
                        }
                        continue;
                    }
                    if (curObf == null) continue;
                    Matcher mm = METHOD_LINE.matcher(line);
                    if (mm.matches()) {
                        String ret = toObfTypeDesc(mm.group(1));
                        String mojName = mm.group(2);
                        String argsStr = mm.group(3).trim();
                        String obfName = mm.group(4);
                        StringBuilder obfDesc = new StringBuilder("(");
                        if (!argsStr.isEmpty()) {
                            for (String a : argsStr.split(",")) {
                                obfDesc.append(toObfTypeDesc(a.trim()));
                            }
                        }
                        obfDesc.append(")").append(ret);
                        obfMethodToMoj.computeIfAbsent(curObf, k -> new HashMap<>()).put(obfName + obfDesc, mojName);
                        continue;
                    }
                    Matcher fm = FIELD_LINE.matcher(line);
                    if (fm.matches()) {
                        String mojName = fm.group(2);
                        String obfName = fm.group(3);
                        obfFieldToMoj.computeIfAbsent(curObf, k -> new HashMap<>()).put(obfName, mojName);
                    }
                }
            }
            // Pass 3: TSRG
            try (ZipFile zf = new ZipFile(MCP_ZIP.toFile())) {
                ZipEntry e = zf.getEntry("config/joined.tsrg");
                try (BufferedReader br = new BufferedReader(new InputStreamReader(zf.getInputStream(e), StandardCharsets.UTF_8))) {
                    br.readLine();
                    String curObf = null;
                    String line;
                    while ((line = br.readLine()) != null) {
                        if (line.isEmpty()) continue;
                        if (!line.startsWith("\t")) {
                            curObf = line.split(" ")[0];
                        } else if (!line.startsWith("\t\t") && curObf != null) {
                            String[] p = line.substring(1).split(" ");
                            if (p.length == 3) {
                                obfFieldToSrg.computeIfAbsent(curObf, k -> new HashMap<>()).put(p[0], p[1]);
                            } else if (p.length == 4 && p[1].startsWith("(")) {
                                obfMethodToSrg.computeIfAbsent(curObf, k -> new HashMap<>()).put(p[0] + p[1], p[2]);
                            }
                        }
                    }
                }
            }
            // Bridge SRG <-> Mojang
            Remapper obfToMojDesc = new Remapper() {
                @Override public String map(String internalName) { return obfToMojClass.getOrDefault(internalName, internalName); }
            };
            for (Map.Entry<String, Map<String, String>> ce : obfFieldToMoj.entrySet()) {
                String obf = ce.getKey();
                String mojCls = obfToMojClass.getOrDefault(obf, obf);
                Map<String, String> srgMap = obfFieldToSrg.getOrDefault(obf, Collections.emptyMap());
                Map<String, String> s2m = srgFieldToMoj.computeIfAbsent(mojCls, k -> new HashMap<>());
                Map<String, String> m2s = mojFieldToSrg.computeIfAbsent(mojCls, k -> new HashMap<>());
                for (Map.Entry<String, String> fe : ce.getValue().entrySet()) {
                    String srgName = srgMap.getOrDefault(fe.getKey(), fe.getKey());
                    String mojName = fe.getValue();
                    s2m.put(srgName, mojName);
                    m2s.put(mojName, srgName);
                }
            }
            for (Map.Entry<String, Map<String, String>> ce : obfMethodToMoj.entrySet()) {
                String obf = ce.getKey();
                String mojCls = obfToMojClass.getOrDefault(obf, obf);
                Map<String, String> srgMap = obfMethodToSrg.getOrDefault(obf, Collections.emptyMap());
                Map<String, String> s2m = srgMethodToMoj.computeIfAbsent(mojCls, k -> new HashMap<>());
                Map<String, String> m2s = mojMethodToSrg.computeIfAbsent(mojCls, k -> new HashMap<>());
                for (Map.Entry<String, String> me : ce.getValue().entrySet()) {
                    String obfKey = me.getKey();
                    int paren = obfKey.indexOf('(');
                    String obfName = obfKey.substring(0, paren);
                    String obfDesc = obfKey.substring(paren);
                    String srgName = srgMap.getOrDefault(obfKey, obfName);
                    String mojName = me.getValue();
                    String mojDesc = obfToMojDesc.mapMethodDesc(obfDesc);
                    s2m.put(srgName + mojDesc, mojName);
                    m2s.put(mojName + mojDesc, srgName);
                }
            }
            // Load class hierarchy from Forge client + vanilla SRG + forge universal
            loadHierarchy(FORGE_CLIENT_JAR);
            loadHierarchy(VANILLA_SRG_JAR);
            loadHierarchy(FORGE_UNIVERSAL_JAR);
        }

        void loadHierarchy(Path jar) throws IOException {
            try (ZipFile zf = new ZipFile(jar.toFile())) {
                Enumeration<? extends ZipEntry> en = zf.entries();
                while (en.hasMoreElements()) {
                    ZipEntry ze = en.nextElement();
                    if (!ze.getName().endsWith(".class")) continue;
                    try (InputStream is = zf.getInputStream(ze)) {
                        ClassReader cr = new ClassReader(is);
                        List<String> ps = new ArrayList<>();
                        if (cr.getSuperName() != null) ps.add(cr.getSuperName());
                        if (cr.getInterfaces() != null) ps.addAll(Arrays.asList(cr.getInterfaces()));
                        parents.putIfAbsent(cr.getClassName(), ps);
                    }
                }
            }
        }

        void addHierarchyFromDir(Path dir) throws IOException {
            try (var stream = Files.walk(dir)) {
                for (Path p : stream.filter(f -> f.toString().endsWith(".class")).toList()) {
                    ClassReader cr = new ClassReader(Files.readAllBytes(p));
                    List<String> ps = new ArrayList<>();
                    if (cr.getSuperName() != null) ps.add(cr.getSuperName());
                    if (cr.getInterfaces() != null) ps.addAll(Arrays.asList(cr.getInterfaces()));
                    parents.put(cr.getClassName(), ps);
                }
            }
        }

        String toObfTypeDesc(String javaType) {
            int dims = 0;
            while (javaType.endsWith("[]")) {
                dims++;
                javaType = javaType.substring(0, javaType.length() - 2);
            }
            String base = switch (javaType) {
                case "void" -> "V";
                case "boolean" -> "Z";
                case "byte" -> "B";
                case "char" -> "C";
                case "short" -> "S";
                case "int" -> "I";
                case "long" -> "J";
                case "float" -> "F";
                case "double" -> "D";
                default -> {
                    String internal = javaType.replace('.', '/');
                    String obf = mojToObfClass.getOrDefault(internal, internal);
                    yield "L" + obf + ";";
                }
            };
            return "[".repeat(dims) + base;
        }

        String lookupMethod(Map<String, Map<String, String>> table, String owner, String name, String desc) {
            if ("<init>".equals(name) || "<clinit>".equals(name)) return name;
            String key = name + desc;
            Deque<String> q = new ArrayDeque<>();
            Set<String> seen = new HashSet<>();
            q.add(owner);
            while (!q.isEmpty()) {
                String cur = q.poll();
                if (!seen.add(cur)) continue;
                Map<String, String> m = table.get(cur);
                if (m != null && m.containsKey(key)) return m.get(key);
                List<String> ps = parents.get(cur);
                if (ps != null) q.addAll(ps);
            }
            return name;
        }

        String lookupField(Map<String, Map<String, String>> table, String owner, String name) {
            Deque<String> q = new ArrayDeque<>();
            Set<String> seen = new HashSet<>();
            q.add(owner);
            while (!q.isEmpty()) {
                String cur = q.poll();
                if (!seen.add(cur)) continue;
                Map<String, String> m = table.get(cur);
                if (m != null && m.containsKey(name)) return m.get(name);
                List<String> ps = parents.get(cur);
                if (ps != null) q.addAll(ps);
            }
            return name;
        }

        Remapper srgToMoj() {
            return new Remapper() {
                @Override public String mapMethodName(String owner, String name, String desc) { return lookupMethod(srgMethodToMoj, owner, name, desc); }
                @Override public String mapFieldName(String owner, String name, String desc) { return lookupField(srgFieldToMoj, owner, name); }
            };
        }

        Remapper mojToSrg() {
            return new Remapper() {
                @Override public String mapMethodName(String owner, String name, String desc) { return lookupMethod(mojMethodToSrg, owner, name, desc); }
                @Override public String mapFieldName(String owner, String name, String desc) { return lookupField(mojFieldToSrg, owner, name); }
            };
        }
    }

    public static void main(String[] args) throws Exception {
        long t0 = System.currentTimeMillis();
        SrgMojMapper mapper = new SrgMojMapper();
        mapper.load();

        // Step 1: Build mojmap compile jar (cached)
        if (!Files.exists(COMPILE_MC_JAR)) {
            System.out.println("Generating Mojmap compile jar for Forge 47.4.32...");
            Remapper s2m = mapper.srgToMoj();
            Set<String> written = new HashSet<>();
            try (JarOutputStream jos = new JarOutputStream(Files.newOutputStream(COMPILE_MC_JAR))) {
                for (Path srcJar : new Path[]{FORGE_CLIENT_JAR, FORGE_UNIVERSAL_JAR, VANILLA_SRG_JAR}) {
                    try (ZipFile zf = new ZipFile(srcJar.toFile())) {
                        Enumeration<? extends ZipEntry> en = zf.entries();
                        while (en.hasMoreElements()) {
                            ZipEntry ze = en.nextElement();
                            if (!ze.getName().endsWith(".class")) continue;
                            if (!written.add(ze.getName())) continue;
                            try (InputStream is = zf.getInputStream(ze)) {
                                byte[] bytes = is.readAllBytes();
                                ClassWriter cw = new ClassWriter(0);
                                new ClassReader(bytes).accept(new ClassRemapper(cw, s2m), 0);
                                jos.putNextEntry(new ZipEntry(ze.getName()));
                                jos.write(cw.toByteArray());
                                jos.closeEntry();
                            }
                        }
                    }
                }
            }
            System.out.printf("Built %s (%d classes) in %dms%n", COMPILE_MC_JAR.getFileName(), written.size(), System.currentTimeMillis() - t0);
        }

        // Step 2: Compile oracle sources with JDK 17 javac
        Path mojClasses = ORACLE_DIR.resolve("build\\classes-moj");
        Path srgClasses = ORACLE_DIR.resolve("build\\classes-srg");
        Files.createDirectories(mojClasses);
        Files.createDirectories(srgClasses);

        List<String> cpEntries = new ArrayList<>();
        cpEntries.add(COMPILE_MC_JAR.toString());
        // Add all jars from forge-client/libraries and mc-client-libs
        for (Path libRoot : new Path[]{CACHE.resolve("forge-client\\libraries"), CACHE.resolve("mc-client-libs")}) {
            if (!Files.exists(libRoot)) continue;
            try (var s = Files.walk(libRoot)) {
                s.filter(p -> p.toString().endsWith(".jar"))
                 .filter(p -> !p.getFileName().toString().contains("-srg.jar"))
                 .filter(p -> !p.getFileName().toString().contains("-slim.jar"))
                 .filter(p -> !p.getFileName().toString().startsWith("forge-1.20.1-47.4.32-"))
                 .forEach(p -> cpEntries.add(p.toString()));
            }
        }

        List<String> sources = new ArrayList<>();
        try (var s = Files.walk(ORACLE_DIR.resolve("src\\main\\java"))) {
            s.filter(p -> p.toString().endsWith(".java")).forEach(p -> sources.add(p.toString()));
        }

        List<String> cmd = new ArrayList<>();
        cmd.add("C:\\Program Files\\Java\\jdk-17\\bin\\javac.exe");
        cmd.add("-encoding"); cmd.add("UTF-8");
        cmd.add("--release"); cmd.add("17");
        cmd.add("-cp"); cmd.add(String.join(";", cpEntries));
        cmd.add("-d"); cmd.add(mojClasses.toString());
        cmd.addAll(sources);

        Process p = new ProcessBuilder(cmd).inheritIO().start();
        int rc = p.waitFor();
        if (rc != 0) throw new RuntimeException("javac failed with exit code " + rc);

        // Step 3: Remap compiled classes from Mojmap -> SRG and package jar
        mapper.addHierarchyFromDir(mojClasses);
        Remapper m2s = mapper.mojToSrg();
        Files.createDirectories(OUT_JAR.getParent());
        Manifest mf = new Manifest();
        mf.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
        try (JarOutputStream jos = new JarOutputStream(Files.newOutputStream(OUT_JAR), mf)) {
            try (var s = Files.walk(mojClasses)) {
                for (Path cls : s.filter(f -> f.toString().endsWith(".class")).toList()) {
                    String rel = mojClasses.relativize(cls).toString().replace('\\', '/');
                    byte[] raw = Files.readAllBytes(cls);
                    ClassWriter cw = new ClassWriter(0);
                    new ClassReader(raw).accept(new ClassRemapper(cw, m2s), 0);
                    jos.putNextEntry(new ZipEntry(rel));
                    jos.write(cw.toByteArray());
                    jos.closeEntry();
                }
            }
            // Add META-INF/mods.toml and pack.mcmeta with properties expanded
            Map<String, String> props = Map.of(
                    "${mod_id}", "pilot_oracle",
                    "${mod_version}", "0.1.0",
                    "${mod_name}", "Pilot Forge Oracle",
                    "${mod_authors}", "Artynis",
                    "${mod_license}", "LGPL-2.1-only",
                    "${mod_description}", "Forge 47.4.32 baseline oracle for tasks/01-pilot.md S1-S5.",
                    "${loader_version_range}", "[47,)",
                    "${forge_version_range}", "[47,)",
                    "${minecraft_version_range}", "[1.20.1,1.20.2)"
            );
            Path resDir = ORACLE_DIR.resolve("src\\main\\resources");
            try (var s = Files.walk(resDir)) {
                for (Path rf : s.filter(Files::isRegularFile).toList()) {
                    String rel = resDir.relativize(rf).toString().replace('\\', '/');
                    String content = Files.readString(rf, StandardCharsets.UTF_8);
                    for (var kv : props.entrySet()) content = content.replace(kv.getKey(), kv.getValue());
                    jos.putNextEntry(new ZipEntry(rel));
                    jos.write(content.getBytes(StandardCharsets.UTF_8));
                    jos.closeEntry();
                }
            }
        }
        System.out.printf("Packaged %s in %dms%n", OUT_JAR, System.currentTimeMillis() - t0);
    }
}
