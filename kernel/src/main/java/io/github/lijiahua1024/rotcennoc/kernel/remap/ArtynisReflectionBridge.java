package io.github.lijiahua1024.rotcennoc.kernel.remap;

import org.objectweb.asm.Type;

import java.lang.invoke.MethodType;

/**
 * Runtime SRG/Mojang -> Intermediary reflection name remapper called from bytecode-rewritten
 * reflection sites inside remapped external Forge mods (Class.forName, Class.getDeclaredField/getField,
 * Class.getDeclaredMethod/getMethod, MethodHandles.Lookup.find*).
 *
 * Preserves @CallerSensitive semantics because the original reflection call remains in the caller class
 * and only the name argument is translated beforehand. All operations are idempotent on already-mapped
 * Intermediary or non-Minecraft names.
 */
public final class ArtynisReflectionBridge {
    private static volatile SrgToIntermediaryMapper mapper;

    private ArtynisReflectionBridge() {}

    public static void init(SrgToIntermediaryMapper srgMapper) {
        mapper = srgMapper;
    }

    public static String remapClassName(String dotOrInternalName) {
        SrgToIntermediaryMapper m = mapper;
        if (m == null || dotOrInternalName == null || dotOrInternalName.isEmpty()) {
            return dotOrInternalName;
        }
        if (dotOrInternalName.startsWith("[")) {
            // Array class descriptor, e.g. "[Lnet.minecraft.world.item.ItemStack;"
            int semi = dotOrInternalName.indexOf(';');
            int lIdx = dotOrInternalName.indexOf('L');
            if (lIdx >= 0 && semi > lIdx) {
                String innerDot = dotOrInternalName.substring(lIdx + 1, semi);
                String mapped = remapClassName(innerDot);
                if (!mapped.equals(innerDot)) {
                    return dotOrInternalName.substring(0, lIdx + 1) + mapped + dotOrInternalName.substring(semi);
                }
            }
            return dotOrInternalName;
        }
        if (!dotOrInternalName.startsWith("net.minecraft.") && !dotOrInternalName.startsWith("com.mojang.")) {
            return dotOrInternalName;
        }
        String internal = dotOrInternalName.replace('.', '/');
        if (!m.isKnownMojClassOrInner(internal)) {
            return dotOrInternalName;
        }
        String mapped = m.mapClass(internal);
        return mapped.equals(internal) ? dotOrInternalName : mapped.replace('/', '.');
    }

    public static Class<?> forName(String name, boolean initialize, ClassLoader loader) throws ClassNotFoundException {
        return Class.forName(remapClassName(name), initialize, loader);
    }

    /**
     * Strips leading forward slash(es) from resource paths passed to {@code ClassLoader.getResource*},
     * matching Forge's {@code ModuleClassLoader} behavior on {@code KnotClassLoader} / {@code URLClassLoader}
     * (Task 14 §4, Task 18 Item 4).
     */
    public static String normalizeClassLoaderResourcePath(String name) {
        if (name == null || name.isEmpty() || name.charAt(0) != '/') {
            return name;
        }
        int idx = 0;
        while (idx < name.length() && name.charAt(idx) == '/') {
            idx++;
        }
        return name.substring(idx);
    }

    public static String remapFieldNameSimple(String fieldName) {
        SrgToIntermediaryMapper m = mapper;
        if (m == null || fieldName == null || fieldName.isEmpty()) {
            return fieldName;
        }
        return m.remapUniqueSrgField(fieldName);
    }

    public static String remapFieldName(Class<?> owner, String fieldName) {
        SrgToIntermediaryMapper m = mapper;
        if (m == null || fieldName == null || fieldName.isEmpty()) {
            return fieldName;
        }
        if (owner != null) {
            String ownerInter = owner.getName().replace('.', '/');
            String ownerMoj = m.interToMoj(ownerInter);
            String mapped = m.mapFieldName(ownerMoj, fieldName);
            if (!mapped.equals(fieldName)) {
                return mapped;
            }
        }
        return m.remapUniqueSrgField(fieldName);
    }

    public static String remapMethodName(Class<?> owner, String methodName, Class<?>[] paramTypes) {
        SrgToIntermediaryMapper m = mapper;
        if (m == null || methodName == null || methodName.isEmpty()) {
            return methodName;
        }
        // Fast path: SRG method names (m_<digits>_) map unambiguously
        if (m.isUniqueSrgMethod(methodName)) {
            return m.remapUniqueSrgMethod(methodName);
        }
        if (owner != null && paramTypes != null) {
            String ownerInter = owner.getName().replace('.', '/');
            String ownerMoj = m.interToMoj(ownerInter);
            // Try matching against owner's methods if parameter types are known
            StringBuilder paramPrefix = new StringBuilder("(");
            for (Class<?> pt : paramTypes) {
                if (pt == null) return methodName;
                String desc = Type.getDescriptor(pt);
                paramPrefix.append(interDescToMoj(m, desc));
            }
            paramPrefix.append(')');
            // Check exact methods with any return type on owner hierarchy if needed
            String unique = m.remapUniqueSrgMethod(methodName);
            if (!unique.equals(methodName)) {
                return unique;
            }
        }
        return m.remapUniqueSrgMethod(methodName);
    }

    public static String remapMethodNameSimple(String methodName) {
        SrgToIntermediaryMapper m = mapper;
        if (m == null || methodName == null || methodName.isEmpty()) {
            return methodName;
        }
        return m.remapUniqueSrgMethod(methodName);
    }

    public static String remapMethodNameForHandle(Class<?> owner, String methodName, MethodType methodType) {
        SrgToIntermediaryMapper m = mapper;
        if (m == null || methodName == null || methodName.isEmpty()) {
            return methodName;
        }
        if (owner != null && methodType != null) {
            String ownerMoj = m.interToMoj(owner.getName().replace('.', '/'));
            String mojDesc = interMethodDescToMoj(m, methodType.toMethodDescriptorString());
            String mapped = m.mapMethodName(ownerMoj, methodName, mojDesc);
            if (!mapped.equals(methodName)) {
                return mapped;
            }
        }
        return m.remapUniqueSrgMethod(methodName);
    }

    private static String interMethodDescToMoj(SrgToIntermediaryMapper m, String interDesc) {
        Type mt = Type.getMethodType(interDesc);
        Type[] args = mt.getArgumentTypes();
        StringBuilder sb = new StringBuilder("(");
        for (Type a : args) {
            sb.append(interDescToMoj(m, a.getDescriptor()));
        }
        sb.append(')').append(interDescToMoj(m, mt.getReturnType().getDescriptor()));
        return sb.toString();
    }

    private static String interDescToMoj(SrgToIntermediaryMapper m, String desc) {
        int arr = 0;
        while (arr < desc.length() && desc.charAt(arr) == '[') arr++;
        if (arr < desc.length() && desc.charAt(arr) == 'L' && desc.endsWith(";")) {
            String inner = desc.substring(arr + 1, desc.length() - 1);
            String moj = m.interToMoj(inner);
            if (!moj.equals(inner)) {
                return desc.substring(0, arr + 1) + moj + ";";
            }
        }
        return desc;
    }
}
