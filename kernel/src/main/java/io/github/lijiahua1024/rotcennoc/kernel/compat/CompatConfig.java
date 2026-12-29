package io.github.lijiahua1024.rotcennoc.kernel.compat;

import java.io.File;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Runtime system-property configuration for the D30 per-mod compatibility layer ({@code compat/}).
 */
public final class CompatConfig {
    private CompatConfig() {}

    public static boolean isEnabled() {
        return Boolean.parseBoolean(System.getProperty("artynis.compat.enabled", "true"));
    }

    public static List<Path> extraCompatPaths() {
        String raw = System.getProperty("artynis.compat.dirs", "").trim();
        if (raw.isEmpty()) {
            return List.of();
        }
        List<Path> out = new ArrayList<>();
        for (String tok : raw.split(java.util.regex.Pattern.quote(File.pathSeparator))) {
            String trimmed = tok.trim();
            if (!trimmed.isEmpty()) {
                out.add(Path.of(trimmed).toAbsolutePath().normalize());
            }
        }
        return Collections.unmodifiableList(out);
    }

    public static String reportOutPath() {
        return System.getProperty("artynis.compat.reportOut", "").trim();
    }
}
