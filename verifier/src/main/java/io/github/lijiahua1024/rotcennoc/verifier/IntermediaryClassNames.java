package io.github.lijiahua1024.rotcennoc.verifier;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Loads exact Fabric Intermediary to official Mojang class-name mappings from cached official
 * ProGuard mappings and {@code intermediary-1.20.1-v2.jar} so trace log logger names emitted by
 * Fabric/Artynis ({@code net.minecraft.class_NNNN}) can be mapped to Mojang names before exact
 * comparison against Real Forge traces without relaxing logger comparison.
 */
final class IntermediaryClassNames {
    private static final String MOJANG_CLIENT_REL =
            "forge-client/libraries/net/minecraft/client/1.20.1-20230612.114412/client-1.20.1-20230612.114412-mappings.txt";
    private static final String MOJANG_SERVER_REL =
            "forge-server/libraries/net/minecraft/server/1.20.1-20230612.114412/server-1.20.1-20230612.114412-mappings.txt";
    private static final String INTERMEDIARY_JAR_REL = "downloads/intermediary-1.20.1-v2.jar";

    private static final Map<String, Map<String, String>> CACHE = new ConcurrentHashMap<>();

    private IntermediaryClassNames() {
    }

    static Map<String, String> loadDefault() {
        String mojProp = System.getProperty("rotcennoc.mojangMappings", "").trim();
        String interProp = System.getProperty("rotcennoc.intermediaryJar", "").trim();
        if (!mojProp.isEmpty() && !interProp.isEmpty()) {
            Path moj = Path.of(mojProp);
            Path inter = Path.of(interProp);
            if (Files.isRegularFile(moj) && Files.isRegularFile(inter)) {
                return loadCached(moj, inter);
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
            Path mojClient = cacheDir.resolve(MOJANG_CLIENT_REL);
            if (Files.isRegularFile(mojClient)) {
                return loadCached(mojClient, inter);
            }
            Path mojServer = cacheDir.resolve(MOJANG_SERVER_REL);
            if (Files.isRegularFile(mojServer)) {
                return loadCached(mojServer, inter);
            }
        }
        return Map.of();
    }

    private static Map<String, String> loadCached(Path mojangMappings, Path intermediaryJar) {
        String key = mojangMappings.toAbsolutePath().normalize() + "|" + intermediaryJar.toAbsolutePath().normalize();
        return CACHE.computeIfAbsent(key, k -> {
            try {
                return loadFromFiles(mojangMappings, intermediaryJar);
            } catch (IOException e) {
                throw new IllegalStateException("Failed to load Intermediary->Mojang class mappings (" + k + ")", e);
            }
        });
    }

    static Map<String, String> loadFromFiles(Path mojangMappings, Path intermediaryJar) throws IOException {
        Map<String, String> obfToMojDot = new HashMap<>(8192);
        for (String raw : Files.readAllLines(mojangMappings, StandardCharsets.UTF_8)) {
            if (raw.isEmpty() || raw.charAt(0) == '#' || Character.isWhitespace(raw.charAt(0))) {
                continue;
            }
            int arrow = raw.indexOf(" -> ");
            if (arrow <= 0) {
                continue;
            }
            String mojDot = raw.substring(0, arrow).trim();
            String right = raw.substring(arrow + 4).trim();
            if (right.endsWith(":")) {
                right = right.substring(0, right.length() - 1).trim();
            }
            String obfSlash = right.replace('.', '/');
            obfToMojDot.put(obfSlash, mojDot);
        }

        Map<String, String> interDotToMojDot = new HashMap<>(8192);
        try (ZipFile zf = new ZipFile(intermediaryJar.toFile())) {
            ZipEntry entry = zf.getEntry("mappings/mappings.tiny");
            if (entry == null) {
                throw new IOException("Missing mappings/mappings.tiny in " + intermediaryJar);
            }
            try (InputStream is = zf.getInputStream(entry)) {
                String text = new String(is.readAllBytes(), StandardCharsets.UTF_8);
                for (String line : text.split("\r?\n")) {
                    if (!line.startsWith("c\t")) {
                        continue;
                    }
                    String[] parts = line.split("\t");
                    if (parts.length < 3) {
                        continue;
                    }
                    String obfSlash = parts[1];
                    String interDot = parts[2].replace('/', '.');
                    String mojDot = obfToMojDot.get(obfSlash);
                    if (mojDot != null && !mojDot.equals(interDot)) {
                        interDotToMojDot.put(interDot, mojDot);
                    }
                }
            }
        }
        return Collections.unmodifiableMap(interDotToMojDot);
    }

    /**
     * Translates an Intermediary dot-separated class name (including trailing anonymous numeric inner
     * suffixes like {@code net.minecraft.class_1863$1}) to its official Mojang name. Names not in
     * {@code interToMoj} are returned verbatim.
     */
    static String toMojang(String name, Map<String, String> interToMoj) {
        if (name == null || name.isEmpty() || interToMoj == null || interToMoj.isEmpty()) {
            return name;
        }
        String exact = interToMoj.get(name);
        if (exact != null) {
            return exact;
        }
        int split = name.length();
        while (true) {
            int dollar = name.lastIndexOf('$', split - 1);
            if (dollar <= 0 || dollar + 1 >= split) {
                return name;
            }
            boolean allDigits = true;
            for (int i = dollar + 1; i < split; i++) {
                if (!Character.isDigit(name.charAt(i))) {
                    allDigits = false;
                    break;
                }
            }
            if (!allDigits) {
                return name;
            }
            String prefix = name.substring(0, dollar);
            String mapped = interToMoj.get(prefix);
            if (mapped != null) {
                return mapped + name.substring(dollar);
            }
            split = dollar;
        }
    }
}
