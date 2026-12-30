package io.github.lijiahua1024.rotcennoc.kernel.cache;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/**
 * Stamp format and atomic file replacement helpers for kernel-generated cache jars:
 * source fingerprint prefix plus the size and SHA-256 of every output jar, so truncated
 * or modified cached jars are detected and regenerated cleanly.
 */
public final class CacheStamp {
    private CacheStamp() {}

    public static String stampFor(String prefix, Path... outputs) throws IOException {
        StringBuilder sb = new StringBuilder(prefix);
        for (Path p : outputs) {
            sb.append("|out=").append(Files.size(p)).append(':').append(sha256(p));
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
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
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

    private static String sha256(Path file) throws IOException {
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
        byte[] digest = md.digest();
        StringBuilder sb = new StringBuilder(digest.length * 2);
        for (byte b : digest) {
            sb.append(Character.forDigit((b >> 4) & 0xF, 16));
            sb.append(Character.forDigit(b & 0xF, 16));
        }
        return sb.toString();
    }
}
