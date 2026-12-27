package io.github.lijiahua1024.rotcennoc.kernel.bridge;

import java.net.URI;
import java.net.URL;
import java.nio.file.Path;
import java.security.CodeSource;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Runtime caller-origin dispatcher used by D28 structurally merged {@code net.minecraftforge.*}
 * classes when a shared method has neither a dual-origin instance flag nor a dual-origin parameter.
 * Distinguishes Forge-side callers (Forge runtime jars, remapped Forge mod jars, and kernel) from
 * Fabric-side callers (Fabric mod jars) strictly by classpath CodeSource, with zero mod-name checks.
 */
public final class ArtynisCollisionDispatch {
    private static final StackWalker STACK_WALKER =
            StackWalker.getInstance(StackWalker.Option.RETAIN_CLASS_REFERENCE);
    private static final Set<Path> FORGE_CODE_SOURCES = ConcurrentHashMap.newKeySet();
    private static final ConcurrentHashMap<Class<?>, Boolean> CALLER_IS_FABRIC_CACHE = new ConcurrentHashMap<>();

    private ArtynisCollisionDispatch() {}

    public static void registerForgeCodeSource(Path path) {
        if (path != null) {
            FORGE_CODE_SOURCES.add(path.toAbsolutePath().normalize());
            CALLER_IS_FABRIC_CACHE.clear();
        }
    }

    public static void registerForgeCodeSourceForClass(Class<?> cls) {
        Path p = resolveCodeSourcePath(cls);
        if (p != null) {
            registerForgeCodeSource(p);
        }
    }

    /**
     * Returns {@code true} if the first non-JDK caller outside {@code ownerClass} originates from
     * a Fabric mod jar rather than any registered Forge runtime / remapped Forge mod jar.
     */
    public static boolean isFabricCaller(Class<?> ownerClass) {
        Class<?> caller = STACK_WALKER.walk(frames -> frames
                .map(StackWalker.StackFrame::getDeclaringClass)
                .filter(c -> c != ArtynisCollisionDispatch.class && c != ownerClass && !isJdkClass(c))
                .findFirst()
                .orElse(null));
        if (caller == null) {
            return false;
        }
        return CALLER_IS_FABRIC_CACHE.computeIfAbsent(caller, ArtynisCollisionDispatch::computeIsFabricClass);
    }

    private static boolean computeIsFabricClass(Class<?> cls) {
        Path codePath = resolveCodeSourcePath(cls);
        if (codePath == null) {
            return false;
        }
        return !FORGE_CODE_SOURCES.contains(codePath);
    }

    private static boolean isJdkClass(Class<?> cls) {
        String name = cls.getName();
        return name.startsWith("java.")
                || name.startsWith("javax.")
                || name.startsWith("jdk.")
                || name.startsWith("sun.");
    }

    private static Path resolveCodeSourcePath(Class<?> cls) {
        if (cls == null || cls.getProtectionDomain() == null) {
            return null;
        }
        CodeSource cs = cls.getProtectionDomain().getCodeSource();
        if (cs == null || cs.getLocation() == null) {
            return null;
        }
        return urlToNormalizedPath(cs.getLocation());
    }

    private static Path urlToNormalizedPath(URL url) {
        try {
            String spec = url.toString();
            if (spec.startsWith("jar:")) {
                spec = spec.substring(4);
                int bang = spec.indexOf("!/");
                if (bang >= 0) {
                    spec = spec.substring(0, bang);
                }
            }
            URI uri = URI.create(spec);
            if ("file".equalsIgnoreCase(uri.getScheme())) {
                return Path.of(uri).toAbsolutePath().normalize();
            }
        } catch (Exception ignored) {
            // Non-file URL (e.g. jrt:/ or synthetic union): treat as non-Fabric default below
        }
        return null;
    }
}
