package io.github.lijiahua1024.rotcennoc.kernel.compat;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.net.JarURLConnection;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Unified discovery and loader for D30 compatibility adapters.
 * Both {@code compat/<adapter>/} directories and standalone published {@code .jar} adapters share
 * the exact same {@link #loadFromPath(Path)} parsing and activation path via
 * {@value #DESCRIPTOR_PATH}.
 */
public final class CompatPackLoader {
    private static final Logger LOGGER = LoggerFactory.getLogger("artynis-compat");
    public static final String DESCRIPTOR_PATH = "META-INF/artynis-compat.json";

    public record DiscoveredPack(
            Path sourcePath,
            boolean directory,
            boolean alreadyOnClasspath,
            String sourceLabel,
            CompatDescriptor descriptor
    ) {}

    public record LoadError(String sourceLabel, String errorMessage) {}

    public record DiscoveryOutcome(List<DiscoveredPack> packs, List<LoadError> errors) {}

    private CompatPackLoader() {}

    /**
     * Loads a single compatibility pack from either an exploded directory containing
     * {@code META-INF/artynis-compat.json} or a {@code .jar} archive containing the same entry.
     */
    public static Optional<DiscoveredPack> loadFromPath(Path path, boolean alreadyOnClasspath) throws IOException {
        if (path == null || !Files.exists(path)) {
            return Optional.empty();
        }
        Path norm = path.toAbsolutePath().normalize();
        if (Files.isDirectory(norm)) {
            Path descFile = norm.resolve(DESCRIPTOR_PATH);
            if (!Files.isRegularFile(descFile)) {
                return Optional.empty();
            }
            String json = Files.readString(descFile, StandardCharsets.UTF_8);
            String label = "dir:" + norm;
            CompatDescriptor desc = CompatDescriptor.parse(json, label);
            return Optional.of(new DiscoveredPack(norm, true, alreadyOnClasspath, label, desc));
        }
        if (Files.isRegularFile(norm) && norm.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".jar")) {
            try (ZipFile zf = new ZipFile(norm.toFile())) {
                ZipEntry ze = zf.getEntry(DESCRIPTOR_PATH);
                if (ze == null || ze.isDirectory()) {
                    return Optional.empty();
                }
                String json;
                try (InputStream is = zf.getInputStream(ze)) {
                    json = new String(is.readAllBytes(), StandardCharsets.UTF_8);
                }
                String label = "jar:" + norm;
                CompatDescriptor desc = CompatDescriptor.parse(json, label);
                return Optional.of(new DiscoveredPack(norm, false, alreadyOnClasspath, label, desc));
            }
        }
        return Optional.empty();
    }

    /**
     * Discovers all compatibility packs across:
     * 1) Explicit paths in {@code extraPaths} (each path may be a single pack dir/jar or a parent dir
     *    such as {@code compat/} holding adapter subdirectories and/or jars),
     * 2) {@code <gameDir>/artynis-compat/} (directories and jars),
     * 3) {@code <gameDir>/mods/*.jar} (standalone published compat jars),
     * 4) {@code cl.getResources("META-INF/artynis-compat.json")} (already-on-classpath compat packs).
     */
    public static DiscoveryOutcome discoverAll(Path gameDir, List<Path> extraPaths, ClassLoader cl) {
        Map<Path, DiscoveredPack> byPath = new LinkedHashMap<>();
        List<LoadError> errors = new ArrayList<>();

        if (extraPaths != null) {
            for (Path p : extraPaths) {
                scanRootOrPack(p, false, byPath, errors);
            }
        }

        if (gameDir != null) {
            Path gameCompatDir = gameDir.resolve("artynis-compat");
            if (Files.isDirectory(gameCompatDir)) {
                scanContainerDirectory(gameCompatDir, false, byPath, errors);
            }
            Path modsDir = gameDir.resolve("mods");
            if (Files.isDirectory(modsDir)) {
                scanJarsInDirectory(modsDir, false, byPath, errors);
            }
        }

        if (cl != null) {
            try {
                Enumeration<URL> urls = cl.getResources(DESCRIPTOR_PATH);
                while (urls.hasMoreElements()) {
                    URL url = urls.nextElement();
                    Path container = resolveContainerPath(url);
                    if (container != null) {
                        Path norm = container.toAbsolutePath().normalize();
                        if (byPath.containsKey(norm)) {
                            DiscoveredPack prev = byPath.get(norm);
                            if (!prev.alreadyOnClasspath()) {
                                byPath.put(norm, new DiscoveredPack(
                                        prev.sourcePath(), prev.directory(), true, prev.sourceLabel(), prev.descriptor()
                                ));
                            }
                        } else {
                            tryLoadSingle(norm, true, byPath, errors);
                        }
                    }
                }
            } catch (IOException e) {
                errors.add(new LoadError("classpath:" + DESCRIPTOR_PATH, e.toString()));
                LOGGER.error("[ArtynisCompat] Failed scanning classpath for {}: {}", DESCRIPTOR_PATH, e.toString());
            }
        }

        List<DiscoveredPack> packs = new ArrayList<>(byPath.values());
        packs.sort(Comparator.comparing((DiscoveredPack p) -> p.descriptor().id())
                .thenComparing(p -> p.sourcePath().toString()));
        return new DiscoveryOutcome(Collections.unmodifiableList(packs), Collections.unmodifiableList(errors));
    }

    private static void scanRootOrPack(
            Path path,
            boolean alreadyOnClasspath,
            Map<Path, DiscoveredPack> out,
            List<LoadError> errors
    ) {
        if (path == null || !Files.exists(path)) return;
        Path norm = path.toAbsolutePath().normalize();
        if (Files.isRegularFile(norm)) {
            tryLoadSingle(norm, alreadyOnClasspath, out, errors);
            return;
        }
        if (Files.isDirectory(norm)) {
            if (Files.isRegularFile(norm.resolve(DESCRIPTOR_PATH))) {
                tryLoadSingle(norm, alreadyOnClasspath, out, errors);
            } else {
                scanContainerDirectory(norm, alreadyOnClasspath, out, errors);
            }
        }
    }

    private static void scanContainerDirectory(
            Path dir,
            boolean alreadyOnClasspath,
            Map<Path, DiscoveredPack> out,
            List<LoadError> errors
    ) {
        try (Stream<Path> s = Files.list(dir)) {
            List<Path> children = s.sorted(Comparator.comparing(p -> p.getFileName().toString().toLowerCase(Locale.ROOT)))
                    .toList();
            for (Path child : children) {
                if (Files.isDirectory(child) || child.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".jar")) {
                    tryLoadSingle(child, alreadyOnClasspath, out, errors);
                }
            }
        } catch (IOException e) {
            errors.add(new LoadError("dir:" + dir, e.toString()));
            LOGGER.error("[ArtynisCompat] Failed listing compat directory {}: {}", dir, e.toString());
        }
    }

    private static void scanJarsInDirectory(
            Path dir,
            boolean alreadyOnClasspath,
            Map<Path, DiscoveredPack> out,
            List<LoadError> errors
    ) {
        try (Stream<Path> s = Files.list(dir)) {
            List<Path> jars = s.filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".jar"))
                    .sorted(Comparator.comparing(p -> p.getFileName().toString().toLowerCase(Locale.ROOT)))
                    .toList();
            for (Path jar : jars) {
                tryLoadSingle(jar, alreadyOnClasspath, out, errors);
            }
        } catch (IOException e) {
            errors.add(new LoadError("mods:" + dir, e.toString()));
            LOGGER.error("[ArtynisCompat] Failed listing jars in {}: {}", dir, e.toString());
        }
    }

    private static void tryLoadSingle(
            Path path,
            boolean alreadyOnClasspath,
            Map<Path, DiscoveredPack> out,
            List<LoadError> errors
    ) {
        Path norm = path.toAbsolutePath().normalize();
        if (out.containsKey(norm)) return;
        try {
            Optional<DiscoveredPack> loaded = loadFromPath(norm, alreadyOnClasspath);
            loaded.ifPresent(pack -> out.put(norm, pack));
        } catch (Throwable t) {
            String msg = t.getClass().getSimpleName() + ": " + t.getMessage();
            errors.add(new LoadError(norm.toString(), msg));
            LOGGER.error("[ArtynisCompat] Invalid compat descriptor at {}: {}", norm, msg);
        }
    }

    private static Path resolveContainerPath(URL resourceUrl) {
        try {
            String proto = resourceUrl.getProtocol();
            if ("jar".equalsIgnoreCase(proto)) {
                JarURLConnection conn = (JarURLConnection) resourceUrl.openConnection();
                URI jarUri = conn.getJarFileURL().toURI();
                if ("file".equalsIgnoreCase(jarUri.getScheme())) {
                    return Path.of(jarUri);
                }
            } else if ("file".equalsIgnoreCase(proto)) {
                Path filePath = Path.of(resourceUrl.toURI());
                // <root>/META-INF/artynis-compat.json -> <root>
                Path metaInf = filePath.getParent();
                return metaInf != null ? metaInf.getParent() : null;
            }
        } catch (Throwable t) {
            LOGGER.debug("[ArtynisCompat] Could not resolve container path for {}: {}", resourceUrl, t.toString());
        }
        return null;
    }
}
