package io.github.lijiahua1024.rotcennoc.kernel.cache;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.CodeSource;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

/**
 * Pure-JDK stamp format, SHA-256 hashing, kernel CodeSource fingerprinting, and atomic file
 * replacement helpers for kernel-generated cache jars. Keeps zero Forge/FML dependencies so
 * early bootstrap steps can verify stamps before Forge runtime libraries enter KnotClassLoader.
 */
public final class CacheStamp {
    private static volatile String cachedCodeSourceDigest;

    private CacheStamp() {}

    public static String stampFor(String prefix, Path... outputs) throws IOException {
        StringBuilder sb = new StringBuilder(prefix);
        for (Path p : outputs) {
            sb.append("|out=").append(Files.size(p)).append(':').append(sha256File(p));
        }
        return sb.toString();
    }

    public static boolean matches(Path stampFile, String expectedPrefix, Path... outputs) throws IOException {
        if (!Files.isRegularFile(stampFile)) {
            return false;
        }
        for (Path p : outputs) {
            if (!Files.isRegularFile(p)) {
                return false;
            }
        }
        String actual;
        try {
            actual = Files.readString(stampFile, StandardCharsets.UTF_8).trim();
        } catch (IOException e) {
            return false;
        }
        String expected = stampFor(expectedPrefix, outputs);
        return expected.equals(actual);
    }

    public static String kernelFingerprint(String schemaVersion) {
        String digest = codeSourceDigest();
        return digest.isEmpty() ? schemaVersion : (schemaVersion + "|" + digest);
    }

    private static String codeSourceDigest() {
        String existing = cachedCodeSourceDigest;
        if (existing != null) {
            return existing;
        }
        String computed = "";
        try {
            CodeSource cs = CacheStamp.class.getProtectionDomain() != null
                    ? CacheStamp.class.getProtectionDomain().getCodeSource() : null;
            URL loc = cs != null ? cs.getLocation() : null;
            computed = computeLocationDigest(loc);
            if (computed.isEmpty()) {
                try (InputStream is = CacheStamp.class.getResourceAsStream("CacheStamp.class")) {
                    if (is != null) {
                        computed = "cls-" + sha256Bytes(is.readAllBytes()).substring(0, 16);
                    }
                }
            }
        } catch (Exception e) {
            computed = "";
        }
        cachedCodeSourceDigest = computed;
        return computed;
    }

    static String computeLocationDigest(URL loc) throws Exception {
        if (loc == null) {
            return "";
        }
        Path p = resolveCodeSourceFile(loc);
        if (p == null) {
            return "";
        }
        if (Files.isRegularFile(p)) {
            String baseHex = sha256File(p);
            String nestedEntry = resolveCodeSourceNestedArchiveEntry(loc);
            if (nestedEntry != null && !nestedEntry.isEmpty()) {
                return sha256Bytes((baseHex + "!" + nestedEntry).getBytes(StandardCharsets.UTF_8)).substring(0, 16);
            }
            return baseHex.substring(0, 16);
        }
        if (Files.isDirectory(p)) {
            List<Path> classFiles;
            try (Stream<Path> walk = Files.walk(p)) {
                classFiles = walk.filter(f -> Files.isRegularFile(f) && f.getFileName().toString().endsWith(".class"))
                        .sorted(Comparator.comparing(f -> p.relativize(f).toString().replace('\\', '/')))
                        .toList();
            }
            if (!classFiles.isEmpty()) {
                StringBuilder dirAcc = new StringBuilder();
                for (Path cf : classFiles) {
                    dirAcc.append(p.relativize(cf).toString().replace('\\', '/'))
                            .append(':')
                            .append(sha256File(cf))
                            .append('\n');
                }
                return "dir-" + sha256Bytes(dirAcc.toString().getBytes(StandardCharsets.UTF_8)).substring(0, 16);
            }
        }
        return "";
    }

    public static Path resolveCodeSourceFile(URL loc) {
        if (loc == null) {
            return null;
        }
        try {
            URI uri = loc.toURI();
            if ("file".equalsIgnoreCase(uri.getScheme())) {
                return Path.of(uri);
            }
        } catch (Exception ignored) {
            // Fall through to jar:file:...!/ unwrapping
        }
        String raw = loc.toExternalForm();
        while (raw.regionMatches(true, 0, "jar:", 0, 4)) {
            raw = raw.substring(4);
        }
        int bang = raw.indexOf("!/");
        if (bang >= 0) {
            raw = raw.substring(0, bang);
        }
        try {
            URI fileUri = new URL(raw).toURI();
            if ("file".equalsIgnoreCase(fileUri.getScheme())) {
                return Path.of(fileUri);
            }
        } catch (Exception ignored) {
            return null;
        }
        return null;
    }

    public static String resolveCodeSourceNestedArchiveEntry(URL loc) {
        if (loc == null) {
            return null;
        }
        String raw = loc.toExternalForm();
        while (raw.regionMatches(true, 0, "jar:", 0, 4)) {
            raw = raw.substring(4);
        }
        int bang = raw.indexOf("!/");
        if (bang < 0) {
            return null;
        }
        String afterFirst = raw.substring(bang + 2);
        if (afterFirst.isEmpty()) {
            return null;
        }
        int secondBang = afterFirst.indexOf("!/");
        String candidate = secondBang >= 0 ? afterFirst.substring(0, secondBang) : afterFirst;
        if (candidate.endsWith(".jar") || candidate.endsWith(".zip")) {
            return candidate;
        }
        return null;
    }

    public static Path createTempSibling(Path target, String suffix) throws IOException {
        Path parent = target.toAbsolutePath().getParent();
        if (parent == null) {
            throw new IOException("Target path has no parent directory: " + target);
        }
        Files.createDirectories(parent);
        return Files.createTempFile(parent, target.getFileName().toString() + ".", suffix);
    }

    public static void moveAtomically(Path tmp, Path target) throws IOException {
        try {
            try {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException moveErr) {
            // Windows refuses to replace a file another thread or process holds open. If that file
            // already has exactly these bytes, the other writer did the job.
            if (!Files.isRegularFile(target) || Files.mismatch(tmp, target) != -1L) {
                throw moveErr;
            }
            Files.delete(tmp);
        }
    }

    public static void writeAtomically(Path stampFile, String content) throws IOException {
        Path tmp = createTempSibling(stampFile, ".tmp");
        try {
            Files.writeString(tmp, content, StandardCharsets.UTF_8);
            moveAtomically(tmp, stampFile);
        } catch (IOException | RuntimeException e) {
            try {
                Files.deleteIfExists(tmp);
            } catch (IOException suppressed) {
                e.addSuppressed(suppressed);
            }
            throw e;
        }
    }

    public static String sha256File(Path file) throws IOException {
        MessageDigest md;
        try {
            md = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
        try (InputStream in = Files.newInputStream(file)) {
            byte[] buf = new byte[1 << 16];
            int n;
            while ((n = in.read(buf)) > 0) {
                md.update(buf, 0, n);
            }
        }
        return toHex(md.digest());
    }

    public static String sha256Bytes(byte[] bytes) {
        MessageDigest md;
        try {
            md = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
        return toHex(md.digest(bytes));
    }

    private static String toHex(byte[] digest) {
        StringBuilder sb = new StringBuilder(digest.length * 2);
        for (byte b : digest) {
            sb.append(Character.forDigit((b >> 4) & 0xF, 16));
            sb.append(Character.forDigit(b & 0xF, 16));
        }
        return sb.toString();
    }
}
