package net.minecraftforge.fml.loading;

import java.io.InputStream;
import java.net.URI;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.CodeSource;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.jar.JarInputStream;
import java.util.jar.Manifest;
import io.github.lijiahua1024.rotcennoc.kernel.cache.CacheStamp;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Artynis Rotcennoc replacement #9/9 (fmlloader-1.20.1-47.4.32.jar):
 * Fabric Loader's KnotClassDelegate defines packages with null Specification/Implementation
 * metadata. This replacement falls back to reading META-INF/MANIFEST.MF (both per-package
 * entries and main attributes) directly from the class's CodeSource JAR so ForgeVersion,
 * MCPVersion, and LanguageLoadingProvider receive real manifest versions.
 */
public class JarVersionLookupHandler {
    private static final Logger LOGGER = LoggerFactory.getLogger("artynis-jar-version");
    private static final Manifest EMPTY_MANIFEST = new Manifest();
    private static final Map<String, Manifest> MANIFEST_CACHE = new ConcurrentHashMap<>();

    public static Optional<String> getImplementationVersion(final String pkgName) {
        Package pkg = Package.getPackage(pkgName);
        return pkg != null ? Optional.ofNullable(pkg.getImplementationVersion()) : Optional.empty();
    }

    public static Optional<String> getSpecificationVersion(final String pkgName) {
        Package pkg = Package.getPackage(pkgName);
        return pkg != null ? Optional.ofNullable(pkg.getSpecificationVersion()) : Optional.empty();
    }

    public static Optional<String> getImplementationVersion(final Class<?> clazz) {
        Package pkg = clazz.getPackage();
        if (pkg != null && pkg.getImplementationVersion() != null) {
            return Optional.of(pkg.getImplementationVersion());
        }
        return lookupFromManifest(clazz, Attributes.Name.IMPLEMENTATION_VERSION);
    }

    public static Optional<String> getImplementationTitle(final Class<?> clazz) {
        Package pkg = clazz.getPackage();
        if (pkg != null && pkg.getImplementationTitle() != null) {
            return Optional.of(pkg.getImplementationTitle());
        }
        return lookupFromManifest(clazz, Attributes.Name.IMPLEMENTATION_TITLE);
    }

    public static Optional<String> getSpecificationVersion(final Class<?> clazz) {
        Package pkg = clazz.getPackage();
        if (pkg != null && pkg.getSpecificationVersion() != null) {
            return Optional.of(pkg.getSpecificationVersion());
        }
        return lookupFromManifest(clazz, Attributes.Name.SPECIFICATION_VERSION);
    }

    private static Optional<String> lookupFromManifest(Class<?> clazz, Attributes.Name attr) {
        if (clazz == null) {
            return Optional.empty();
        }
        Manifest manifest = loadManifestFor(clazz);
        if (manifest == EMPTY_MANIFEST) {
            return Optional.empty();
        }
        String pkgName = clazz.getPackageName();
        if (pkgName != null && !pkgName.isEmpty()) {
            String pkgEntry = pkgName.replace('.', '/') + "/";
            Attributes pkgAttrs = manifest.getAttributes(pkgEntry);
            if (pkgAttrs != null) {
                String val = pkgAttrs.getValue(attr);
                if (val != null && !val.isEmpty()) {
                    return Optional.of(val);
                }
            }
            // Also check ancestor package entries (e.g. net/minecraftforge/)
            int dot = pkgName.lastIndexOf('.');
            while (dot > 0) {
                String parentEntry = pkgName.substring(0, dot).replace('.', '/') + "/";
                Attributes parentAttrs = manifest.getAttributes(parentEntry);
                if (parentAttrs != null) {
                    String val = parentAttrs.getValue(attr);
                    if (val != null && !val.isEmpty()) {
                        return Optional.of(val);
                    }
                }
                dot = pkgName.lastIndexOf('.', dot - 1);
            }
        }
        String mainVal = manifest.getMainAttributes().getValue(attr);
        return (mainVal != null && !mainVal.isEmpty()) ? Optional.of(mainVal) : Optional.empty();
    }

    private static Manifest loadManifestFor(Class<?> clazz) {
        CodeSource cs = clazz.getProtectionDomain() != null ? clazz.getProtectionDomain().getCodeSource() : null;
        URL location = cs != null ? cs.getLocation() : null;
        if (location == null) {
            return EMPTY_MANIFEST;
        }
        return MANIFEST_CACHE.computeIfAbsent(location.toExternalForm(), key -> {
            try {
                CacheStamp.ResolvedCodeSource rcs = CacheStamp.resolveCodeSourcePath(location);
                if (rcs == null || rcs.path() == null) {
                    return EMPTY_MANIFEST;
                }
                Path path = rcs.path();
                if (Files.isDirectory(path)) {
                    Path mfPath = path.resolve(JarFile.MANIFEST_NAME);
                    if (Files.isRegularFile(mfPath)) {
                        try (InputStream is = Files.newInputStream(mfPath)) {
                            return new Manifest(is);
                        }
                    }
                    return EMPTY_MANIFEST;
                }
                if (Files.isRegularFile(path)) {
                    try (JarFile jf = new JarFile(path.toFile())) {
                        if (rcs.nestedEntry() != null && !rcs.nestedEntry().isEmpty()) {
                            JarEntry nestedJe = jf.getJarEntry(rcs.nestedEntry());
                            if (nestedJe != null) {
                                try (JarInputStream jis = new JarInputStream(jf.getInputStream(nestedJe))) {
                                    Manifest nestedMf = jis.getManifest();
                                    if (nestedMf != null) {
                                        return nestedMf;
                                    }
                                    JarEntry entry;
                                    while ((entry = jis.getNextJarEntry()) != null) {
                                        if (JarFile.MANIFEST_NAME.equalsIgnoreCase(entry.getName())) {
                                            return new Manifest(jis);
                                        }
                                    }
                                }
                            }
                        }
                        Manifest m = jf.getManifest();
                        if (m != null) {
                            return m;
                        }
                        JarEntry je = jf.getJarEntry(JarFile.MANIFEST_NAME);
                        if (je != null) {
                            try (InputStream is = jf.getInputStream(je)) {
                                return new Manifest(is);
                            }
                        }
                    }
                }
            } catch (Exception e) {
                LOGGER.warn("Failed to read MANIFEST.MF from code source {}", location, e);
            }
            return EMPTY_MANIFEST;
        });
    }
}
