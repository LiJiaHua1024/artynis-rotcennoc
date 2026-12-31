package io.github.lijiahua1024.rotcennoc.kernel.remap;

import io.github.lijiahua1024.rotcennoc.kernel.adapt.MixinAutoAdapter;
import net.fabricmc.loader.impl.launch.FabricLauncher;
import net.fabricmc.loader.impl.launch.FabricLauncherBase;
import org.objectweb.asm.Type;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.asm.mixin.Mixins;
import org.spongepowered.asm.mixin.extensibility.IMixinConfig;
import org.spongepowered.asm.mixin.transformer.Config;

import java.io.IOException;
import java.lang.invoke.MethodType;
import java.lang.reflect.Field;
import java.net.URL;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.Map;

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
    private static final Logger LOGGER = LoggerFactory.getLogger("artynis-reflection-bridge");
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

    /**
     * Resolves a Mixin configuration resource name passed to {@code Mixins.addConfiguration} by an
     * external Forge mod (such as an {@code IMixinConnector}) to its per-jar isolated alias whenever
     * another mod on the flat {@code KnotClassLoader} already registered or also bundles that same
     * config resource path.
     */
    public static String resolveForgeMixinConfig(String rawConfigPath, String jarSha256, Class<?> caller) {
        if (rawConfigPath == null || rawConfigPath.isEmpty() || jarSha256 == null || jarSha256.isEmpty()) {
            return rawConfigPath;
        }
        String norm = normalizeClassLoaderResourcePath(rawConfigPath);
        if (norm.isEmpty()) {
            return rawConfigPath;
        }
        String isoCfg = ForgeModRemapper.isolatedMixinConfigName(jarSha256, norm);
        ClassLoader cl = resolveActiveClassLoader(caller, isoCfg);
        if (cl == null || cl.getResource(isoCfg) == null) {
            return rawConfigPath;
        }
        if (isSpongeMixinConfigAlreadyRegistered(rawConfigPath, norm) || hasMultipleClasspathResources(cl, norm)) {
            LOGGER.info("[ArtynisRemap] Redirecting Forge connector Mixin config '{}' -> '{}' to prevent flat-classpath collision",
                rawConfigPath, isoCfg);
            return isoCfg;
        }
        return rawConfigPath;
    }

    public static String[] resolveForgeMixinConfigs(String[] rawConfigs, String jarSha256, Class<?> caller) {
        if (rawConfigs == null || rawConfigs.length == 0 || jarSha256 == null || jarSha256.isEmpty()) {
            return rawConfigs;
        }
        String[] out = null;
        for (int i = 0; i < rawConfigs.length; i++) {
            String resolved = resolveForgeMixinConfig(rawConfigs[i], jarSha256, caller);
            if (resolved != null && !resolved.equals(rawConfigs[i])) {
                if (out == null) {
                    out = rawConfigs.clone();
                }
                out[i] = resolved;
            }
        }
        return out != null ? out : rawConfigs;
    }

    private static ClassLoader resolveActiveClassLoader(Class<?> caller, String isoCfg) {
        List<ClassLoader> candidates = new ArrayList<>(4);
        if (caller != null && caller.getClassLoader() != null) {
            candidates.add(caller.getClassLoader());
        }
        try {
            FabricLauncher launcher = FabricLauncherBase.getLauncher();
            if (launcher != null && launcher.getTargetClassLoader() != null) {
                candidates.add(launcher.getTargetClassLoader());
            }
        } catch (Throwable t) {
            LOGGER.debug("FabricLauncher unavailable while resolving Mixin connector ClassLoader: {}", t.toString());
        }
        ClassLoader ctx = Thread.currentThread().getContextClassLoader();
        if (ctx != null) {
            candidates.add(ctx);
        }
        ClassLoader own = ArtynisReflectionBridge.class.getClassLoader();
        if (own != null) {
            candidates.add(own);
        }
        for (ClassLoader cl : candidates) {
            if (cl.getResource(isoCfg) != null) {
                return cl;
            }
        }
        return candidates.isEmpty() ? null : candidates.get(0);
    }

    @SuppressWarnings("unchecked")
    private static boolean isSpongeMixinConfigAlreadyRegistered(String rawCfg, String normCfg) {
        try {
            for (IMixinConfig ic : MixinAutoAdapter.collectAllRegisteredConfigs()) {
                if (ic != null && matchesConfigName(ic.getName(), rawCfg, normCfg)) {
                    return true;
                }
            }
        } catch (Throwable t) {
            LOGGER.debug("Could not inspect registered IMixinConfigs: {}", t.toString());
        }
        try {
            for (Config c : Mixins.getConfigs()) {
                if (c != null && matchesConfigName(c.getName(), rawCfg, normCfg)) {
                    return true;
                }
            }
        } catch (Throwable t) {
            LOGGER.debug("Could not inspect Mixins.getConfigs(): {}", t.toString());
        }
        try {
            Field allField = Config.class.getDeclaredField("allConfigs");
            allField.setAccessible(true);
            Map<String, Config> allMap = (Map<String, Config>) allField.get(null);
            if (allMap != null) {
                for (String k : allMap.keySet()) {
                    if (matchesConfigName(k, rawCfg, normCfg)) {
                        return true;
                    }
                }
            }
        } catch (Throwable t) {
            LOGGER.debug("Could not inspect Sponge Config.allConfigs: {}", t.toString());
        }
        return false;
    }

    private static boolean matchesConfigName(String candidate, String rawCfg, String normCfg) {
        if (candidate == null) return false;
        if (candidate.equals(rawCfg) || candidate.equals(normCfg)) return true;
        String candNorm = normalizeClassLoaderResourcePath(candidate);
        return candNorm.equals(normCfg);
    }

    private static boolean hasMultipleClasspathResources(ClassLoader cl, String resourcePath) {
        try {
            Enumeration<URL> en = cl.getResources(resourcePath);
            int count = 0;
            while (en.hasMoreElements()) {
                en.nextElement();
                count++;
                if (count > 1) {
                    return true;
                }
            }
            return false;
        } catch (IOException e) {
            LOGGER.debug("Could not enumerate classpath resources for {}: {}", resourcePath, e.toString());
            return false;
        }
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
