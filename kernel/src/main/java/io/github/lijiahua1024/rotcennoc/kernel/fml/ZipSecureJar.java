package io.github.lijiahua1024.rotcennoc.kernel.fml;

import cpw.mods.jarhandling.SecureJar;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.lang.module.ModuleDescriptor;
import java.net.URI;
import java.nio.file.FileSystem;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.CodeSigner;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.jar.Attributes;
import java.util.jar.JarFile;
import java.util.jar.Manifest;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Standard JDK ZipFileSystem-backed {@link SecureJar} implementation for KnotClassLoader.
 * Avoids cpw.mods.jarhandling.impl.Jar's static lookup of UnionFileSystemProvider via
 * FileSystemProvider.installedProviders() (which only searches the JVM system classloader).
 */
public final class ZipSecureJar implements SecureJar, AutoCloseable {
    private final Path primaryPath;
    private final Path rootPath;
    private final FileSystem ownedFileSystem;
    private final String moduleName;
    private final Manifest manifest;
    private final ModuleDataProvider moduleDataProvider;
    private volatile Set<String> packages;
    private volatile List<Provider> providers;
    private volatile ModuleDescriptor descriptor;

    private ZipSecureJar(Path primaryPath, Path rootPath, FileSystem ownedFileSystem, String moduleName, Manifest manifest) {
        this.primaryPath = primaryPath;
        this.rootPath = rootPath;
        this.ownedFileSystem = ownedFileSystem;
        this.moduleName = moduleName;
        this.manifest = manifest;
        this.moduleDataProvider = new ZipModuleDataProvider();
    }

    public static ZipSecureJar from(Path path, String moduleName) {
        Path normalized = path.toAbsolutePath().normalize();
        if (!Files.exists(normalized)) {
            throw new IllegalArgumentException("Jar path does not exist: " + normalized);
        }
        try {
            Path root;
            FileSystem ownedFs = null;
            if (Files.isDirectory(normalized)) {
                root = normalized;
            } else {
                // Keep ZipFileSystem open for the lifetime of the ModFile / PathPackResources
                ownedFs = FileSystems.newFileSystem(normalized, Map.of("releaseVersion", Runtime.version()));
                root = ownedFs.getPath("/");
            }
            Manifest manifest = new Manifest();
            Path mfPath = root.resolve(JarFile.MANIFEST_NAME);
            if (Files.exists(mfPath)) {
                try (InputStream is = Files.newInputStream(mfPath)) {
                    manifest = new Manifest(is);
                }
            }
            return new ZipSecureJar(normalized, root, ownedFs, moduleName, manifest);
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to open ZipSecureJar for " + normalized, e);
        }
    }

    @Override
    public void close() throws IOException {
        if (ownedFileSystem != null && ownedFileSystem.isOpen()) {
            ownedFileSystem.close();
        }
    }

    @Override
    public ModuleDataProvider moduleDataProvider() {
        return moduleDataProvider;
    }

    @Override
    public Path getPrimaryPath() {
        return primaryPath;
    }

    @Override
    public CodeSigner[] getManifestSigners() {
        return null;
    }

    @Override
    public Status verifyPath(Path path) {
        return Status.UNVERIFIED;
    }

    @Override
    public Status getFileStatus(String name) {
        return Status.UNVERIFIED;
    }

    @Override
    public Attributes getTrustedManifestEntries(String name) {
        return manifest.getAttributes(name);
    }

    @Override
    public boolean hasSecurityData() {
        return false;
    }

    @Override
    public Set<String> getPackages() {
        Set<String> pkgs = this.packages;
        if (pkgs == null) {
            try (Stream<Path> walk = Files.walk(rootPath)) {
                pkgs = walk
                        .filter(Files::isRegularFile)
                        .filter(p -> p.getFileName() != null && p.getFileName().toString().endsWith(".class"))
                        .map(rootPath::relativize)
                        .filter(p -> p.getNameCount() > 1)
                        .filter(p -> !"META-INF".equals(p.getName(0).toString()))
                        .map(Path::getParent)
                        .map(p -> p.toString().replace('\\', '/').replace('/', '.'))
                        .filter(s -> !s.isEmpty())
                        .collect(Collectors.toUnmodifiableSet());
            } catch (IOException e) {
                throw new UncheckedIOException("Failed to enumerate packages in " + primaryPath, e);
            }
            this.packages = pkgs;
        }
        return pkgs;
    }

    @Override
    public List<Provider> getProviders() {
        List<Provider> provs = this.providers;
        if (provs == null) {
            Path services = rootPath.resolve("META-INF/services");
            if (Files.isDirectory(services)) {
                try (Stream<Path> walk = Files.walk(services)) {
                    provs = walk
                            .filter(Files::isRegularFile)
                            .map(p -> Provider.fromPath(p, null))
                            .toList();
                } catch (IOException e) {
                    throw new UncheckedIOException("Failed to enumerate service providers in " + primaryPath, e);
                }
            } else {
                provs = List.of();
            }
            this.providers = provs;
        }
        return provs;
    }

    @Override
    public String name() {
        return moduleName;
    }

    @Override
    public Path getPath(String first, String... rest) {
        Path p = rootPath;
        p = resolveSegment(p, first);
        if (rest != null) {
            for (String segment : rest) {
                p = resolveSegment(p, segment);
            }
        }
        return p;
    }

    private static Path resolveSegment(Path base, String segment) {
        if (segment == null || segment.isEmpty() || "/".equals(segment)) {
            return base;
        }
        String norm = segment.replace('\\', '/');
        while (norm.startsWith("/")) {
            norm = norm.substring(1);
        }
        if (norm.isEmpty()) {
            return base;
        }
        return base.resolve(norm);
    }

    @Override
    public Path getRootPath() {
        return rootPath;
    }

    @Override
    public String toString() {
        return "ZipSecureJar[" + primaryPath + "]";
    }

    private ModuleDescriptor getOrBuildDescriptor() {
        ModuleDescriptor d = this.descriptor;
        if (d == null) {
            d = ModuleDescriptor.newAutomaticModule(moduleName)
                    .packages(getPackages())
                    .build();
            this.descriptor = d;
        }
        return d;
    }

    private final class ZipModuleDataProvider implements ModuleDataProvider {
        @Override
        public String name() {
            return moduleName;
        }

        @Override
        public ModuleDescriptor descriptor() {
            return getOrBuildDescriptor();
        }

        @Override
        public URI uri() {
            return rootPath.toUri();
        }

        @Override
        public Optional<URI> findFile(String name) {
            Path p = getPath(name);
            return Files.exists(p) ? Optional.of(p.toUri()) : Optional.empty();
        }

        @Override
        public Optional<InputStream> open(String name) {
            Path p = getPath(name);
            if (!Files.exists(p)) {
                return Optional.empty();
            }
            try {
                return Optional.of(Files.newInputStream(p));
            } catch (IOException e) {
                throw new UncheckedIOException("Failed to open " + name + " from " + primaryPath, e);
            }
        }

        @Override
        public Manifest getManifest() {
            return manifest;
        }

        @Override
        public CodeSigner[] verifyAndGetSigners(String cname, byte[] bytes) {
            return null;
        }
    }
}
