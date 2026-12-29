import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodNode;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * Strips specified Fabric API mixin injector method(s) (or entire mixin class registrations)
 * inside a nested sub-jar of fabric-api-*.jar into a temporary copy.
 * Used in Task 11 Item 2 tests to prove each Fabric-side test fails when the targeted
 * Fabric API injection is removed ("去掉那个注入后失败").
 *
 * Usage:
 *   java -cp <asm+asm-tree+this> FabricMixinStripper <srcFabricApiJar> <dstFabricApiJar> <spec>...
 *
 * Each <spec> has the form:
 *   <subJarPrefix>|<mixinClassInternal>|<methodSpec>
 * where:
 *   - <subJarPrefix> matches META-INF/jars/<subJarPrefix>*.jar (e.g. "fabric-loot-api-v2-")
 *   - <mixinClassInternal> is e.g. "net/fabricmc/fabric/mixin/loot/LootManagerMixin"
 *   - <methodSpec> is:
 *       *REMOVE_MIXIN*        -> removes the mixin entry from *.mixins.json in that sub-jar
 *       <methodName>          -> removes all methods with that name from the mixin class
 *       <methodName>:<desc>   -> removes exact method name+descriptor from the mixin class
 */
public final class FabricMixinStripper {
    private record Spec(String raw, String subJarPrefix, String mixinClassInternal, String methodSpec) {}

    public static void main(String[] args) throws IOException {
        if (args.length < 3) {
            System.err.println("Usage: FabricMixinStripper <srcFabricApiJar> <dstFabricApiJar> <subJarPrefix>|<mixinInternal>|<methodSpec>...");
            System.exit(2);
        }
        Path srcJar = Path.of(args[0]);
        Path dstJar = Path.of(args[1]);
        List<Spec> specs = new ArrayList<>();
        for (int i = 2; i < args.length; i++) {
            String raw = args[i].trim();
            String[] parts = raw.split("\\|", -1);
            if (parts.length != 3 || parts[0].isEmpty() || parts[1].isEmpty() || parts[2].isEmpty()) {
                throw new IllegalArgumentException("Invalid spec (expected subJarPrefix|mixinInternal|methodSpec): " + raw);
            }
            specs.add(new Spec(raw, parts[0], parts[1].replace('.', '/'), parts[2]));
        }

        Map<String, List<Spec>> specsBySubJarPrefix = new HashMap<>();
        for (Spec s : specs) {
            specsBySubJarPrefix.computeIfAbsent(s.subJarPrefix(), k -> new ArrayList<>()).add(s);
        }

        if (dstJar.getParent() != null) {
            Files.createDirectories(dstJar.getParent());
        }

        Set<String> matchedSpecs = new HashSet<>();
        try (ZipFile zf = new ZipFile(srcJar.toFile());
             JarOutputStream jos = new JarOutputStream(Files.newOutputStream(dstJar))) {
            Enumeration<? extends ZipEntry> en = zf.entries();
            while (en.hasMoreElements()) {
                ZipEntry ze = en.nextElement();
                String name = ze.getName();
                if (isSignatureEntry(name)) {
                    continue;
                }
                if (ze.isDirectory()) {
                    jos.putNextEntry(new JarEntry(name));
                    jos.closeEntry();
                    continue;
                }
                byte[] data;
                try (InputStream is = zf.getInputStream(ze)) {
                    data = is.readAllBytes();
                }

                if ("META-INF/MANIFEST.MF".equalsIgnoreCase(name)) {
                    data = stripManifestDigests(data);
                } else {
                    List<Spec> rootMatching = new ArrayList<>();
                    for (Spec spec : specs) {
                        if ("*ROOT*".equals(spec.subJarPrefix())) {
                            rootMatching.add(spec);
                        }
                    }
                    if (!rootMatching.isEmpty()) {
                        data = patchRootEntry(name, data, rootMatching, matchedSpecs);
                    }
                    List<Spec> matching = findSpecsForEntry(name, specsBySubJarPrefix);
                    if (!matching.isEmpty()) {
                        data = patchSubJar(name, data, matching, matchedSpecs);
                    }
                }

                JarEntry outEntry = new JarEntry(name);
                if (ze.getMethod() == ZipEntry.STORED) {
                    outEntry.setMethod(ZipEntry.STORED);
                    outEntry.setSize(data.length);
                    outEntry.setCompressedSize(data.length);
                    CRC32 crc = new CRC32();
                    crc.update(data);
                    outEntry.setCrc(crc.getValue());
                }
                jos.putNextEntry(outEntry);
                jos.write(data);
                jos.closeEntry();
            }
        }

        for (Spec s : specs) {
            if (!matchedSpecs.contains(s.raw())) {
                throw new IllegalStateException("FabricMixinStripper target was NOT matched/applied: " + s.raw());
            }
        }
        System.out.println("[FabricMixinStripper] Applied " + matchedSpecs.size() + " strip spec(s) -> " + dstJar + ": " + matchedSpecs);
    }

    private static List<Spec> findSpecsForEntry(String entryName, Map<String, List<Spec>> specsByPrefix) {
        if (!entryName.startsWith("META-INF/jars/") || !entryName.endsWith(".jar")) {
            return List.of();
        }
        String fileName = entryName.substring("META-INF/jars/".length());
        List<Spec> out = new ArrayList<>();
        for (Map.Entry<String, List<Spec>> e : specsByPrefix.entrySet()) {
            if (!"*ROOT*".equals(e.getKey()) && fileName.startsWith(e.getKey())) {
                out.addAll(e.getValue());
            }
        }
        return out;
    }

    private static byte[] patchRootEntry(String entryName, byte[] bytes, List<Spec> specs, Set<String> matchedSpecs) {
        List<Spec> methodSpecs = new ArrayList<>();
        List<Spec> removeSpecs = new ArrayList<>();
        for (Spec spec : specs) {
            if ("*REMOVE_MIXIN*".equals(spec.methodSpec())) {
                removeSpecs.add(spec);
            } else if ((spec.mixinClassInternal() + ".class").equals(entryName)) {
                methodSpecs.add(spec);
            }
        }
        if (!methodSpecs.isEmpty()) {
            return stripMethodsFromClass(bytes, methodSpecs, matchedSpecs);
        }
        if (!removeSpecs.isEmpty() && entryName.endsWith(".mixins.json")) {
            return removeMixinsFromJson(bytes, removeSpecs, matchedSpecs);
        }
        return bytes;
    }

    private static byte[] patchSubJar(String subJarName, byte[] rawSubJar, List<Spec> specs, Set<String> matchedSpecs) throws IOException {
        Map<String, List<Spec>> methodSpecsByClass = new HashMap<>();
        List<Spec> removeMixinSpecs = new ArrayList<>();
        for (Spec s : specs) {
            if ("*REMOVE_MIXIN*".equals(s.methodSpec())) {
                removeMixinSpecs.add(s);
            } else {
                methodSpecsByClass.computeIfAbsent(s.mixinClassInternal() + ".class", k -> new ArrayList<>()).add(s);
            }
        }

        ByteArrayOutputStream baos = new ByteArrayOutputStream(rawSubJar.length);
        try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(rawSubJar));
             ZipOutputStream zos = new ZipOutputStream(baos)) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                String entryName = entry.getName();
                if (isSignatureEntry(entryName)) {
                    continue;
                }
                if (entry.isDirectory()) {
                    zos.putNextEntry(new ZipEntry(entryName));
                    zos.closeEntry();
                    continue;
                }
                byte[] bytes = zis.readAllBytes();

                if ("META-INF/MANIFEST.MF".equalsIgnoreCase(entryName)) {
                    bytes = stripManifestDigests(bytes);
                } else {
                    List<Spec> classSpecs = methodSpecsByClass.get(entryName);
                    if (classSpecs != null) {
                        bytes = stripMethodsFromClass(bytes, classSpecs, matchedSpecs);
                    } else if (!removeMixinSpecs.isEmpty() && entryName.endsWith(".mixins.json")) {
                        bytes = removeMixinsFromJson(bytes, removeMixinSpecs, matchedSpecs);
                    }
                }

                zos.putNextEntry(new ZipEntry(entryName));
                zos.write(bytes);
                zos.closeEntry();
            }
        }
        return baos.toByteArray();
    }

    private static boolean isSignatureEntry(String name) {
        String upper = name.toUpperCase(java.util.Locale.ROOT);
        if (!upper.startsWith("META-INF/")) {
            return false;
        }
        String file = upper.substring("META-INF/".length());
        if (file.contains("/")) {
            return false;
        }
        return file.endsWith(".SF")
                || file.endsWith(".RSA")
                || file.endsWith(".DSA")
                || file.endsWith(".EC")
                || file.startsWith("SIG-");
    }

    private static byte[] stripManifestDigests(byte[] manifestBytes) {
        String text = new String(manifestBytes, StandardCharsets.UTF_8);
        String[] lines = text.replace("\r\n", "\n").replace("\r", "\n").split("\n", -1);
        StringBuilder out = new StringBuilder();
        for (String line : lines) {
            if (line.isEmpty()) {
                break;
            }
            out.append(line).append("\r\n");
        }
        out.append("\r\n");
        return out.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] stripMethodsFromClass(byte[] classBytes, List<Spec> specs, Set<String> matchedSpecs) {
        ClassNode cn = new ClassNode();
        new ClassReader(classBytes).accept(cn, 0);
        List<MethodNode> kept = new ArrayList<>(cn.methods.size());
        for (MethodNode mn : cn.methods) {
            boolean strip = false;
            for (Spec s : specs) {
                String ms = s.methodSpec();
                int colon = ms.indexOf(':');
                boolean hit = (colon > 0)
                        ? (mn.name.equals(ms.substring(0, colon)) && mn.desc.equals(ms.substring(colon + 1)))
                        : mn.name.equals(ms);
                if (hit) {
                    strip = true;
                    matchedSpecs.add(s.raw());
                }
            }
            if (!strip) {
                kept.add(mn);
            }
        }
        cn.methods = kept;
        ClassWriter cw = new ClassWriter(0);
        cn.accept(cw);
        return cw.toByteArray();
    }

    private static byte[] removeMixinsFromJson(byte[] jsonBytes, List<Spec> removeSpecs, Set<String> matchedSpecs) {
        String text = new String(jsonBytes, StandardCharsets.UTF_8);
        Matcher pkgMatcher = Pattern.compile("\"package\"\\s*:\\s*\"([^\"]+)\"").matcher(text);
        if (!pkgMatcher.find()) {
            return jsonBytes;
        }
        String pkgDot = pkgMatcher.group(1);
        String pkgSlash = pkgDot.replace('.', '/') + "/";
        String modified = text;
        for (Spec s : removeSpecs) {
            if (!s.mixinClassInternal().startsWith(pkgSlash)) {
                continue;
            }
            String relDot = s.mixinClassInternal().substring(pkgSlash.length()).replace('/', '.');
            String quoted = Pattern.quote("\"" + relDot + "\"");
            // Remove either '"Foo",' or ',"Foo"' or standalone '"Foo"' inside JSON array
            String next = modified.replaceAll(quoted + "\\s*,", "");
            if (next.equals(modified)) {
                next = modified.replaceAll(",\\s*" + quoted, "");
            }
            if (next.equals(modified)) {
                next = modified.replaceAll(quoted, "");
            }
            if (!next.equals(modified)) {
                modified = next;
                matchedSpecs.add(s.raw());
            }
        }
        return modified.getBytes(StandardCharsets.UTF_8);
    }
}
