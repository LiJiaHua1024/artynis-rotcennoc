package io.github.lijiahua1024.rotcennoc.kernel.bridge;

import org.objectweb.asm.Type;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.annotation.Annotation;
import java.lang.reflect.Method;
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
 * Distinguishes Forge-side callers (Forge runtime jars, remapped Forge mod jars, Forge-patched
 * vanilla methods, and Artynis own kernel/patches classes) from third-party Fabric mod callers
 * (Fabric mod jars and third-party Fabric {@code @MixinMerged} handlers on Minecraft classes)
 * strictly by classpath CodeSource and runtime {@code @MixinMerged} metadata, with zero mod-name checks.
 */
public final class ArtynisCollisionDispatch {
    private static final Logger LOGGER = LoggerFactory.getLogger("artynis-d28-dispatch");
    private static final String ARTYNIS_PKG_PREFIX = "io.github.lijiahua1024.rotcennoc.";
    private static final String MIXIN_MERGED_ANN = "org.spongepowered.asm.mixin.transformer.meta.MixinMerged";
    private static final StackWalker STACK_WALKER =
            StackWalker.getInstance(StackWalker.Option.RETAIN_CLASS_REFERENCE);
    private static final Set<Path> FORGE_CODE_SOURCES = ConcurrentHashMap.newKeySet();
    private static final Set<Path> MINECRAFT_CODE_SOURCES = ConcurrentHashMap.newKeySet();
    private static final Set<String> MERGED_CLASS_NAMES = ConcurrentHashMap.newKeySet();
    private static final ConcurrentHashMap<Class<?>, Boolean> CALLER_IS_FABRIC_CACHE = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<MethodFrameKey, Boolean> MINECRAFT_FRAME_CACHE = new ConcurrentHashMap<>();

    private record MethodFrameKey(Class<?> declaringClass, String methodName, String descriptor) {}

    private ArtynisCollisionDispatch() {}

    public static void registerForgeCodeSource(Path path) {
        if (path != null) {
            FORGE_CODE_SOURCES.add(path.toAbsolutePath().normalize());
            CALLER_IS_FABRIC_CACHE.clear();
            MINECRAFT_FRAME_CACHE.clear();
        }
    }

    public static void registerMinecraftCodeSource(Path path) {
        if (path != null) {
            MINECRAFT_CODE_SOURCES.add(path.toAbsolutePath().normalize());
            CALLER_IS_FABRIC_CACHE.clear();
            MINECRAFT_FRAME_CACHE.clear();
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
            MINECRAFT_FRAME_CACHE.clear();
        }
    }

    /**
     * Returns {@code true} if the first non-JDK, non-plumbing caller outside {@code ownerClass}
     * originates from a third-party Fabric mod jar (including third-party Fabric {@code @MixinMerged}
     * methods on Minecraft classes) rather than Forge runtime jars, remapped Forge mods, Artynis
     * kernel/patches, or unmerged/Forge-patched Minecraft methods.
     */
    public static boolean isFabricCaller(Class<?> ownerClass) {
        return STACK_WALKER.walk(frames -> frames
                .filter(f -> {
                    Class<?> c = f.getDeclaringClass();
                    return c != ArtynisCollisionDispatch.class
                            && c != ownerClass
                            && !isJdkClass(c)
                            && !isNeutralPlumbingClass(c);
                })
                .map(f -> {
                    Class<?> c = f.getDeclaringClass();
                    String cname = c.getName();
                    if (MERGED_CLASS_NAMES.contains(cname)) {
                        String m = f.getMethodName();
                        if (m.startsWith("artynis$fab$")) return Boolean.TRUE;
                        if (m.startsWith("artynis$forge$")) return Boolean.FALSE;
                        return null;
                    }
                    if (cname.startsWith(ARTYNIS_PKG_PREFIX)) {
                        return Boolean.FALSE;
                    }
                    Path codePath = resolveCodeSourcePath(c);
                    if (codePath != null && FORGE_CODE_SOURCES.contains(codePath)) {
                        return Boolean.FALSE;
                    }
                    if (isMinecraftGameClass(c, codePath)) {
                        MethodFrameKey key = new MethodFrameKey(c, f.getMethodName(), f.getDescriptor());
                        return MINECRAFT_FRAME_CACHE.computeIfAbsent(key, ArtynisCollisionDispatch::computeIsFabricMinecraftMethod);
                    }
                    return CALLER_IS_FABRIC_CACHE.computeIfAbsent(c, ArtynisCollisionDispatch::computeIsFabricClass);
                })
                .filter(Objects::nonNull)
                .findFirst()
                .orElse(Boolean.FALSE));
    }

    private static boolean computeIsFabricClass(Class<?> cls) {
        if (cls.getName().startsWith(ARTYNIS_PKG_PREFIX)) {
            return false;
        }
        Path codePath = resolveCodeSourcePath(cls);
        if (codePath == null) {
            return false;
        }
        return !FORGE_CODE_SOURCES.contains(codePath) && !MINECRAFT_CODE_SOURCES.contains(codePath);
    }

    private static boolean isMinecraftGameClass(Class<?> cls, Path codePath) {
        if (codePath != null && MINECRAFT_CODE_SOURCES.contains(codePath)) {
            return true;
        }
        String name = cls.getName();
        return (name.startsWith("net.minecraft.") || name.startsWith("com.mojang."))
                && (codePath == null || !FORGE_CODE_SOURCES.contains(codePath));
    }

    private static Boolean computeIsFabricMinecraftMethod(MethodFrameKey key) {
        try {
            Method matched = findMatchingDeclaredMethod(key.declaringClass(), key.methodName(), key.descriptor());
            if (matched == null) {
                return Boolean.FALSE;
            }
            for (Annotation ann : matched.getDeclaredAnnotations()) {
                if (MIXIN_MERGED_ANN.equals(ann.annotationType().getName())) {
                    Method mixinAttr = ann.annotationType().getMethod("mixin");
                    Object rawMixin = mixinAttr.invoke(ann);
                    if (!(rawMixin instanceof String mixinDot) || mixinDot.isEmpty()) {
                        return Boolean.FALSE;
                    }
                    if (mixinDot.startsWith(ARTYNIS_PKG_PREFIX)) {
                        return Boolean.FALSE;
                    }
                    ClassLoader cl = key.declaringClass().getClassLoader();
                    if (cl == null) {
                        cl = ClassLoader.getSystemClassLoader();
                    }
                    URL mixinRes = cl.getResource(mixinDot.replace('.', '/') + ".class");
                    if (mixinRes == null) {
                        return Boolean.FALSE;
                    }
                    Path mixinSource = urlToNormalizedPath(mixinRes);
                    if (mixinSource == null) {
                        return Boolean.FALSE;
                    }
                    return !FORGE_CODE_SOURCES.contains(mixinSource) && !MINECRAFT_CODE_SOURCES.contains(mixinSource);
                }
            }
        } catch (Throwable t) {
            LOGGER.debug("Could not inspect @MixinMerged on {}#{}{}: {}",
                    key.declaringClass().getName(), key.methodName(), key.descriptor(), t.toString());
        }
        return Boolean.FALSE;
    }

    private static Method findMatchingDeclaredMethod(Class<?> cls, String name, String desc) {
        Method nameFallback = null;
        int nameCount = 0;
        for (Method m : cls.getDeclaredMethods()) {
            if (!m.getName().equals(name)) continue;
            if (desc != null && desc.equals(Type.getMethodDescriptor(m))) {
                return m;
            }
            nameFallback = m;
            nameCount++;
        }
        return nameCount == 1 ? nameFallback : null;
    }

    /**
     * Returns {@code true} if {@code cls} originates from any registered Forge runtime jar,
     * remapped external Forge mod jar, or kernel code source.
     */
    public static boolean isForgeClass(Class<?> cls) {
        if (cls == null) {
            return false;
        }
        if (cls.getName().startsWith(ARTYNIS_PKG_PREFIX)) {
            return true;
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

    private static boolean isNeutralPlumbingClass(Class<?> cls) {
        String name = cls.getName();
        return name.startsWith("org.spongepowered.asm.")
                || name.startsWith("com.llamalad7.mixinextras.")
                || name.startsWith("net.fabricmc.loader.");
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
