package io.github.lijiahua1024.rotcennoc.kernel.bridge;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.URI;
import java.net.URL;
import java.nio.file.Path;
import java.security.CodeSource;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Runtime caller-origin dispatcher used by D28 structurally merged {@code net.minecraftforge.*}
 * classes when a shared method has neither a dual-origin instance flag nor a dual-origin parameter.
 * Distinguishes Forge-side callers (Forge runtime jars, remapped Forge mod jars, and kernel) from
 * Fabric-side callers (Fabric mod jars) strictly by classpath CodeSource, with zero mod-name checks.
 */
public final class ArtynisCollisionDispatch {
    private static final Logger LOGGER = LoggerFactory.getLogger("artynis-d28-dispatch");
    private static final StackWalker STACK_WALKER =
            StackWalker.getInstance(StackWalker.Option.RETAIN_CLASS_REFERENCE);
    private static final Set<Path> FORGE_CODE_SOURCES = ConcurrentHashMap.newKeySet();
    private static final Set<String> MERGED_CLASS_NAMES = ConcurrentHashMap.newKeySet();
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

    public static void registerMergedClass(String dotClassName) {
        if (dotClassName != null && !dotClassName.isEmpty()) {
            MERGED_CLASS_NAMES.add(dotClassName);
            CALLER_IS_FABRIC_CACHE.clear();
        }
    }

    /**
     * Returns {@code true} if the first non-JDK caller outside {@code ownerClass} originates from
     * a Fabric mod jar rather than any registered Forge runtime / remapped Forge mod jar.
     * When traversing frames inside D28-merged classes (whose JVM CodeSource may point at the
     * pre-existing Fabric jar), facet-prefixed methods ({@code artynis$fab$} / {@code artynis$forge$})
     * decide the origin directly while neutral wrappers/lambdas continue walking to the enclosing caller.
     */
    public static boolean isFabricCaller(Class<?> ownerClass) {
        return STACK_WALKER.walk(frames -> frames
                .filter(f -> {
                    Class<?> c = f.getDeclaringClass();
                    return c != ArtynisCollisionDispatch.class && c != ownerClass && !isJdkClass(c);
                })
                .map(f -> {
                    Class<?> c = f.getDeclaringClass();
                    if (MERGED_CLASS_NAMES.contains(c.getName())) {
                        String m = f.getMethodName();
                        if (m.startsWith("artynis$fab$")) return Boolean.TRUE;
                        if (m.startsWith("artynis$forge$")) return Boolean.FALSE;
                        return null;
                    }
                    return CALLER_IS_FABRIC_CACHE.computeIfAbsent(c, ArtynisCollisionDispatch::computeIsFabricClass);
                })
                .filter(Objects::nonNull)
                .findFirst()
                .orElse(Boolean.FALSE));
    }

    private static boolean computeIsFabricClass(Class<?> cls) {
        Path codePath = resolveCodeSourcePath(cls);
        if (codePath == null) {
            return false;
        }
        return !FORGE_CODE_SOURCES.contains(codePath);
    }

    /**
     * Returns {@code true} if {@code cls} originates from any registered Forge runtime jar,
     * remapped external Forge mod jar, or kernel code source.
     */
    public static boolean isForgeClass(Class<?> cls) {
        if (cls == null) {
            return false;
        }
        Path codePath = resolveCodeSourcePath(cls);
        return codePath != null && FORGE_CODE_SOURCES.contains(codePath);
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
        } catch (Exception e) {
            LOGGER.debug("Non-file CodeSource URL {}, treating as non-Fabric default: {}", url, e.toString());
        }
        return null;
    }
}
