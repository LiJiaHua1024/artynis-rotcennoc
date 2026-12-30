package io.github.lijiahua1024.rotcennoc.compatjudge;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;
import java.util.Map;
import java.util.TreeMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** Classes of a jar or zip, by internal name. */
final class Classes {
    private Classes() {
    }

    static Map<String, byte[]> read(Path archive) throws IOException {
        Map<String, byte[]> classes = new TreeMap<>();
        try (ZipFile zip = new ZipFile(archive.toFile())) {
            for (ZipEntry entry : zip.stream().toList()) {
                if (entry.isDirectory() || !entry.getName().endsWith(".class")) {
                    continue;
                }
                try (InputStream in = zip.getInputStream(entry)) {
                    classes.put(entry.getName().substring(0, entry.getName().length() - 6), in.readAllBytes());
                }
            }
        }
        return classes;
    }
}
