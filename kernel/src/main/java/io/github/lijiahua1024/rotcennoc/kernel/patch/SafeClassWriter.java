package io.github.lijiahua1024.rotcennoc.kernel.patch;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.*;

/**
 * ASM ClassWriter(COMPUTE_FRAMES) backed by pure bytecode hierarchy lookups so writing
 * transformed classes (e.g. RuntimeEnumExtender, EventSubclassTransformer) never triggers
 * Class.forName / static initializers on game classes.
 */
public final class SafeClassWriter extends ClassWriter {
    private static final Logger LOGGER = LoggerFactory.getLogger("artynis-safe-classwriter");
    public record Meta(String superName, boolean isInterface) {}

    private final MetaSource metaSource;
    private final Map<String, Optional<Meta>> cache = new HashMap<>();

    @FunctionalInterface
    public interface ClassByteSource {
        byte[] findClassBytes(String internalName);

        default ClassLoader backingClassLoader() {
            return null;
        }
    }

    @FunctionalInterface
    public interface MetaSource {
        Meta findMeta(String internalName);
    }

    public SafeClassWriter(int flags, ClassByteSource byteSource) {
        super(flags);
        this.metaSource = name -> {
            byte[] bytes = byteSource.findClassBytes(name);
            if (bytes == null) return null;
            ClassReader cr = new ClassReader(bytes);
            return new Meta(cr.getSuperName(), (cr.getAccess() & Opcodes.ACC_INTERFACE) != 0);
        };
    }

    public SafeClassWriter(int flags, MetaSource metaSource) {
        super(flags);
        this.metaSource = metaSource;
    }

    public static ClassByteSource fromMapAndClassLoader(Map<String, byte[]> byDotName, ClassLoader cl) {
        return new ClassByteSource() {
            @Override
            public byte[] findClassBytes(String internalName) {
                if (byDotName != null) {
                    byte[] b = byDotName.get(internalName.replace('/', '.'));
                    if (b != null) return b;
                    b = byDotName.get(internalName);
                    if (b != null) return b;
                }
                return readFromClassLoader(internalName, cl);
            }

            @Override
            public ClassLoader backingClassLoader() {
                return cl;
            }
        };
    }

    public static MetaSource fromMetaMapAndClassLoader(Map<String, Meta> inMemoryMetas, ClassLoader cl) {
        return internalName -> {
            if (inMemoryMetas != null) {
                Meta m = inMemoryMetas.get(internalName);
                if (m != null) return m;
            }
            byte[] bytes = readFromClassLoader(internalName, cl);
            if (bytes == null) return null;
            ClassReader cr = new ClassReader(bytes);
            return new Meta(cr.getSuperName(), (cr.getAccess() & Opcodes.ACC_INTERFACE) != 0);
        };
    }

    private static byte[] readFromClassLoader(String internalName, ClassLoader cl) {
        String res = internalName + ".class";
        if (cl != null) {
            try (InputStream is = cl.getResourceAsStream(res)) {
                if (is != null) return is.readAllBytes();
            } catch (IOException e) {
                throw new UncheckedIOException("Failed to read " + res + " from classloader " + cl, e);
            }
        }
        try (InputStream is = ClassLoader.getSystemResourceAsStream(res)) {
            if (is != null) return is.readAllBytes();
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to read " + res + " from system classloader", e);
        }
        return null;
    }

    private Meta meta(String internalName) {
        if (internalName == null) return null;
        return cache.computeIfAbsent(internalName, name -> Optional.ofNullable(metaSource.findMeta(name))).orElse(null);
    }

    @Override
    protected String getCommonSuperClass(String type1, String type2) {
        if (type1.equals(type2)) return type1;
        if ("java/lang/Object".equals(type1) || "java/lang/Object".equals(type2)) return "java/lang/Object";
        Meta m1 = meta(type1);
        Meta m2 = meta(type2);
        if (m1 == null || m2 == null || m1.isInterface() || m2.isInterface()) {
            return "java/lang/Object";
        }
        Set<String> ancestors1 = new HashSet<>();
        String cur = type1;
        while (cur != null) {
            ancestors1.add(cur);
            if (cur.equals(type2)) return type2;
            Meta m = meta(cur);
            cur = m != null ? m.superName() : null;
        }
        cur = type2;
        while (cur != null) {
            if (ancestors1.contains(cur)) return cur;
            Meta m = meta(cur);
            cur = m != null ? m.superName() : null;
        }
        return "java/lang/Object";
    }
}
