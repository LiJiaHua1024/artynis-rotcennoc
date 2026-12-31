package io.github.lijiahua1024.rotcennoc.kernel.adapt;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.lijiahua1024.rotcennoc.kernel.ArtynisMixinErrorHandler;
import io.github.lijiahua1024.rotcennoc.kernel.patch.PatchManifest;
import io.github.lijiahua1024.rotcennoc.kernel.patch.SafeClassWriter;
import io.github.lijiahua1024.rotcennoc.kernel.remap.SrgToIntermediaryMapper;
import net.fabricmc.api.EnvType;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.*;
import org.objectweb.asm.tree.analysis.BasicValue;
import org.objectweb.asm.tree.analysis.Frame;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.asm.mixin.MixinEnvironment;
import org.spongepowered.asm.mixin.Mixins;
import org.spongepowered.asm.mixin.extensibility.IMixinConfig;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;
import org.spongepowered.asm.mixin.transformer.ClassInfo;
import org.spongepowered.asm.mixin.transformer.Config;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Orchestrates generic structural Mixin auto-adaptation (Rules R1-R6) and Layer A proactive
 * vanilla fallback across all installed Fabric Mixin configs before Sponge Mixin prepares
 * MixinInfo/ClassInfo (D24, Task 10).
 *
 * Strictly structural: contains zero third-party mod IDs, class names, or path checks.
 */
public final class MixinAutoAdapter {
    private static final Logger LOGGER = LoggerFactory.getLogger("artynis-adapt");
    private static final String GROUP_DESC = "Lorg/spongepowered/asm/mixin/injection/Group;";

    private final Map<String, byte[]> vanillaBytesByInter;
    private final Map<String, byte[]> patchedClassesByDot;
    private final Map<String, ClassNode> vanillaNodes = new ConcurrentHashMap<>();
    private final Map<String, ClassNode> forgeNodes = new ConcurrentHashMap<>();
    private final Map<String, List<String>> hierarchyParents;
    private final PatchManifest manifest;
    private final VanillaFallbackManager fallbackManager;
    private final AdaptModels.AdaptReport report;
    private final boolean mixinExtrasAvailable;
    private final Object stateLock = new Object();
    private final Set<String> processedConfigMixins = ConcurrentHashMap.newKeySet();
    private final Set<String> modifiedMixinInternals = new HashSet<>();
    private final Map<String, MixinMeta> adaptedMixinMeta = new LinkedHashMap<>();
    private final Map<String, Set<String>> mixinToAdaptedMethodKeys = new LinkedHashMap<>();
    private int activeBatchDepth = 0;
    private boolean pendingExternalReconcile = false;

    private record MixinMeta(
            String modId,
            String configName,
            String mixinInternal,
            byte[] origBytes,
            boolean existedInPatched,
            AdaptModels.Refmap refmap
    ) {}

    public MixinAutoAdapter(
            Map<String, byte[]> vanillaBytesByInter,
            Map<String, byte[]> patchedClassesByDot,
            Map<String, List<String>> hierarchyParents,
            PatchManifest manifest,
            SrgToIntermediaryMapper mapper,
            SafeClassWriter.ClassByteSource byteSource,
            boolean mixinExtrasAvailable
    ) {
        this.vanillaBytesByInter = vanillaBytesByInter;
        this.patchedClassesByDot = patchedClassesByDot;
        this.hierarchyParents = hierarchyParents != null ? hierarchyParents : Collections.emptyMap();
        this.manifest = manifest;
        this.mixinExtrasAvailable = mixinExtrasAvailable;
        this.report = new AdaptModels.AdaptReport();
        this.fallbackManager = new VanillaFallbackManager(
                vanillaBytesByInter, patchedClassesByDot, manifest, mapper, byteSource, report
        );
        this.fallbackManager.setOnMethodsRevertedListener(this::onExternalMethodsReverted);
    }

    private void onExternalMethodsReverted(Set<String> newlyReverted) {
        if (newlyReverted == null || newlyReverted.isEmpty()) return;
        for (String key : newlyReverted) {
            int hash = key.indexOf('#');
            if (hash > 0) {
                forgeNodes.remove(key.substring(0, hash));
            }
        }
        synchronized (stateLock) {
            if (activeBatchDepth > 0) {
                pendingExternalReconcile = true;
                return;
            }
            activeBatchDepth++;
        }
        boolean drainedCleanly = false;
        try {
            drainAndExitBatchPass();
            drainedCleanly = true;
        } finally {
            if (!drainedCleanly) {
                synchronized (stateLock) {
                    activeBatchDepth = Math.max(0, activeBatchDepth - 1);
                }
            }
        }
        report.writeIfConfigured();
    }

    /**
     * Collects every registered Mixin config across all Sponge Mixin registries:
     * 1) {@code MixinProcessor.pendingConfigs} (configs already selected by {@code selectConfigs}
     *    before our {@code IMixinConfigPlugin.onLoad} ran, e.g. mods sorting alphabetically before
     *    {@code artynis_rotcennoc}),
     * 2) {@code MixinProcessor.configs} (configs already prepared/active at runtime),
     * 3) {@code Mixins.getConfigs()} (configs still pending selection).
     */
    public static List<IMixinConfig> collectAllRegisteredConfigs() {
        synchronized (ArtynisMixinErrorHandler.resolveMixinMonitor()) {
            return collectAllRegisteredConfigsLocked();
        }
    }

    private static List<IMixinConfig> collectAllRegisteredConfigsLocked() {
        Map<String, IMixinConfig> byName = new LinkedHashMap<>();
        try {
            Object activeTransformer = MixinEnvironment.getCurrentEnvironment().getActiveTransformer();
            if (activeTransformer != null) {
                Object processor = readReflectField(activeTransformer, "processor");
                if (processor != null) {
                    addConfigsFromReflectList(processor, "pendingConfigs", byName);
                    addConfigsFromReflectList(processor, "configs", byName);
                }
            }
        } catch (Throwable t) {
            LOGGER.debug("[ArtynisAdapt] Could not inspect MixinProcessor config lists: {}", t.toString());
        }
        try {
            for (Config wrapper : new ArrayList<>(Mixins.getConfigs())) {
                IMixinConfig cfg = wrapper != null ? wrapper.getConfig() : null;
                if (cfg != null && cfg.getName() != null) {
                    byName.putIfAbsent(cfg.getName(), cfg);
                }
            }
        } catch (Throwable t) {
            LOGGER.debug("[ArtynisAdapt] Could not inspect Mixins.getConfigs(): {}", t.toString());
        }
        return new ArrayList<>(byName.values());
    }

    private static Object readReflectField(Object obj, String fieldName) {
        Class<?> cls = obj.getClass();
        while (cls != null) {
            try {
                java.lang.reflect.Field f = cls.getDeclaredField(fieldName);
                f.setAccessible(true);
                return f.get(obj);
            } catch (NoSuchFieldException e) {
                cls = cls.getSuperclass();
            } catch (Throwable t) {
                return null;
            }
        }
        return null;
    }

    private static void collectPreparedMixinInternals(IMixinConfig cfg, Set<String> out) {
        for (String fieldName : new String[]{"mixins", "pendingMixins"}) {
            Object listObj = readReflectField(cfg, fieldName);
            if (!(listObj instanceof Iterable<?> iterable)) continue;
            for (Object item : iterable) {
                if (item instanceof IMixinInfo info) {
                    String clsName = info.getClassName();
                    if (clsName != null && !clsName.isBlank()) {
                        out.add(clsName.replace('.', '/'));
                    }
                }
            }
        }
    }

    private static void addConfigsFromReflectList(Object processor, String fieldName, Map<String, IMixinConfig> out) {
        Object listObj = readReflectField(processor, fieldName);
        if (!(listObj instanceof Iterable<?> iterable)) return;
        for (Object item : iterable) {
            IMixinConfig cfg = null;
            if (item instanceof IMixinConfig mc) {
                cfg = mc;
            } else if (item instanceof Config wrapper) {
                cfg = wrapper.getConfig();
            }
            if (cfg != null && cfg.getName() != null) {
                out.putIfAbsent(cfg.getName(), cfg);
            }
        }
    }

    @SuppressWarnings("unchecked")
    private static boolean isMixinAlreadyPrepared(String mixinInternal) {
        if (mixinInternal == null) return false;
        synchronized (ArtynisMixinErrorHandler.resolveMixinMonitor()) {
            return isMixinAlreadyPreparedLocked(mixinInternal);
        }
    }

    @SuppressWarnings("unchecked")
    private static boolean isMixinAlreadyPreparedLocked(String mixinInternal) {
        try {
            java.lang.reflect.Field cacheField = ClassInfo.class.getDeclaredField("cache");
            cacheField.setAccessible(true);
            Map<String, ClassInfo> cache = (Map<String, ClassInfo>) cacheField.get(null);
            if (cache == null) return false;
            ClassInfo info = cache.get(mixinInternal);
            return info != null && info.isMixin();
        } catch (Throwable t) {
            return false;
        }
    }

    public static void reloadPreparedMixinBytes(String configName, String mixinDot, byte[] updatedBytes) {
        reloadMixinInSponge(configName, mixinDot, updatedBytes);
    }

    private static void reloadMixinInSponge(String configName, String mixinDot, byte[] newBytes) {
        if (mixinDot == null || newBytes == null) return;
        synchronized (ArtynisMixinErrorHandler.resolveMixinMonitor()) {
            reloadMixinInSpongeLocked(configName, mixinDot, newBytes);
        }
    }

    @SuppressWarnings("unchecked")
    private static void reloadMixinInSpongeLocked(String configName, String mixinDot, byte[] newBytes) {
        String mixinInternal = mixinDot.replace('.', '/');
        try {
            ClassNode newCn = new ClassNode();
            new ClassReader(newBytes).accept(newCn, 0);

            Map<String, ClassInfo> cache = null;
            Object preparedMixinInfo = null;
            try {
                java.lang.reflect.Field cacheField = ClassInfo.class.getDeclaredField("cache");
                cacheField.setAccessible(true);
                cache = (Map<String, ClassInfo>) cacheField.get(null);
                ClassInfo info = cache != null ? cache.get(mixinInternal) : null;
                if (info != null && info.isMixin()) {
                    java.lang.reflect.Field mixinField = ClassInfo.class.getDeclaredField("mixin");
                    mixinField.setAccessible(true);
                    preparedMixinInfo = mixinField.get(info);
                }
            } catch (ReflectiveOperationException e) {
                LOGGER.debug("[ArtynisAdapt] Could not inspect ClassInfo.cache for {}: {}", mixinDot, e.toString());
            }

            if (preparedMixinInfo != null) {
                if (rebuildPreparedMixinInfoLocked(cache, mixinInternal, preparedMixinInfo, newCn)) {
                    return;
                }
            }

            for (IMixinConfig cfg : collectAllRegisteredConfigs()) {
                if (cfg == null) continue;
                if (configName != null && !configName.equals(cfg.getName())) continue;
                if (java.lang.reflect.Proxy.isProxyClass(cfg.getClass())) continue;
                try {
                    java.lang.reflect.Field mixinsField = cfg.getClass().getDeclaredField("mixins");
                    mixinsField.setAccessible(true);
                    Object rawList = mixinsField.get(cfg);
                    if (rawList instanceof List<?> list) {
                        for (Object mi : list) {
                            if (mi instanceof IMixinInfo imi && mixinDot.equals(imi.getClassName())) {
                                if (rebuildPreparedMixinInfoLocked(cache, mixinInternal, mi, newCn)) {
                                    return;
                                }
                            }
                        }
                    }
                } catch (ReflectiveOperationException e) {
                    LOGGER.debug("[ArtynisAdapt] Could not inspect prepared mixins list in {}: {}", cfg.getName(), e.toString());
                }
            }

            // Not prepared yet: drop any unattached cached ClassInfo so future preparation reads updated bytes.
            if (cache != null) {
                cache.remove(mixinInternal);
            }
        } catch (Throwable t) {
            LOGGER.warn("[ArtynisAdapt] Could not reloadMixin {} in config {}: {}", mixinDot, configName, t.toString());
        }
    }

    private static boolean rebuildPreparedMixinInfoLocked(
            Map<String, ClassInfo> cache,
            String mixinInternal,
            Object mixinInfo,
            ClassNode newCn
    ) {
        Class<?> miCls = mixinInfo.getClass();
        ClassInfo prevCached = cache != null ? cache.remove(mixinInternal) : null;
        Object prevInfo = null;
        Object prevType = null;
        Object prevState = null;
        Object prevPending = null;
        java.lang.reflect.Field infoField = null;
        java.lang.reflect.Field typeField = null;
        java.lang.reflect.Field stateField = null;
        java.lang.reflect.Field pendingField = null;
        try {
            infoField = miCls.getDeclaredField("info");
            infoField.setAccessible(true);
            typeField = miCls.getDeclaredField("type");
            typeField.setAccessible(true);
            stateField = miCls.getDeclaredField("state");
            stateField.setAccessible(true);
            pendingField = miCls.getDeclaredField("pendingState");
            pendingField.setAccessible(true);

            prevInfo = infoField.get(mixinInfo);
            prevType = typeField.get(mixinInfo);
            prevState = stateField.get(mixinInfo);
            prevPending = pendingField.get(mixinInfo);

            Class<?> stateCls = Class.forName(
                    "org.spongepowered.asm.mixin.transformer.MixinInfo$State",
                    false,
                    miCls.getClassLoader()
            );
            java.lang.reflect.Constructor<?> stateCtor = stateCls.getDeclaredConstructor(miCls, ClassNode.class);
            stateCtor.setAccessible(true);
            Object freshState = stateCtor.newInstance(mixinInfo, newCn);

            java.lang.reflect.Method getClassInfoMethod = stateCls.getDeclaredMethod("getClassInfo");
            getClassInfoMethod.setAccessible(true);
            Object freshInfo = getClassInfoMethod.invoke(freshState);
            setFieldOrUnsafe(infoField, mixinInfo, freshInfo);

            Class<?> subTypeCls = Class.forName(
                    "org.spongepowered.asm.mixin.transformer.MixinInfo$SubType",
                    false,
                    miCls.getClassLoader()
            );
            java.lang.reflect.Method getTypeForMethod = subTypeCls.getDeclaredMethod("getTypeFor", miCls);
            getTypeForMethod.setAccessible(true);
            Object freshType = getTypeForMethod.invoke(null, mixinInfo);
            setFieldOrUnsafe(typeField, mixinInfo, freshType);

            pendingField.set(mixinInfo, freshState);
            java.lang.reflect.Method validateMethod = miCls.getDeclaredMethod("validate");
            validateMethod.setAccessible(true);
            validateMethod.invoke(mixinInfo);
            return true;
        } catch (Throwable t) {
            try {
                if (infoField != null && prevInfo != null) setFieldOrUnsafe(infoField, mixinInfo, prevInfo);
                if (typeField != null && prevType != null) setFieldOrUnsafe(typeField, mixinInfo, prevType);
                if (stateField != null) stateField.set(mixinInfo, prevState);
                if (pendingField != null) pendingField.set(mixinInfo, prevPending);
            } catch (Throwable restoreErr) {
                LOGGER.warn("[ArtynisAdapt] Failed restoring MixinInfo state for {}: {}", mixinInternal, restoreErr.toString());
            }
            if (cache != null) {
                if (prevCached != null) {
                    cache.put(mixinInternal, prevCached);
                } else {
                    cache.remove(mixinInternal);
                }
            }
            LOGGER.warn("[ArtynisAdapt] Structural reload of prepared MixinInfo {} failed: {}", mixinInternal, t.toString());
            return false;
        }
    }

    private static void setFieldOrUnsafe(java.lang.reflect.Field field, Object target, Object value) throws Exception {
        try {
            field.set(target, value);
        } catch (IllegalAccessException iae) {
            java.lang.reflect.Field unsafeField = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
            unsafeField.setAccessible(true);
            sun.misc.Unsafe unsafe = (sun.misc.Unsafe) unsafeField.get(null);
            long offset = unsafe.objectFieldOffset(field);
            unsafe.putObjectVolatile(target, offset, value);
        }
    }

    public VanillaFallbackManager fallbackManager() { return fallbackManager; }
    public AdaptModels.AdaptReport report() { return report; }
    public Set<String> modifiedMixinInternals() {
        synchronized (stateLock) {
            return Set.copyOf(modifiedMixinInternals);
        }
    }

    /**
     * Scans all currently registered Fabric Mixin configs (via Mixins.getConfigs()), adapts
     * conflicting out-of-list Mixins into {@code patchedClassesByDot}, and triggers Layer A
     * fallback for unadaptable conflicts.
     */
    public void adaptRegisteredConfigs(ClassLoader cl, EnvType envType) {
        if (!MixinAdaptationConfig.isAdaptEnabled() && !MixinAdaptationConfig.isFallbackEnabled()) {
            report.writeIfConfigured();
            return;
        }
        long t0 = System.currentTimeMillis();
        int configsScanned = 0;
        int mixinsScanned = 0;
        int beforeAdapted = report.adapted().size();
        int beforeFallbacks = report.fallbacks().size();

        boolean drainedCleanly = false;
        synchronized (stateLock) {
            activeBatchDepth++;
        }
        try {
            List<IMixinConfig> configs = collectAllRegisteredConfigs();
            for (IMixinConfig cfg : configs) {
                if (cfg == null) continue;
                String cfgName = cfg.getName();
                if (cfgName == null || isInternalOrForgeConfig(cfgName, cfg)) continue;

                String modId = resolveFabricModId(cfg);
                String normCfgName = cfgName.startsWith("/") ? cfgName.substring(1) : cfgName;
                java.net.URL cfgUrl = cl != null ? cl.getResource(normCfgName) : null;
                JsonObject cfgObj = readJsonResource(cl, normCfgName);
                if (cfgObj == null) continue;

                String pkg = cfgObj.has("package") && cfgObj.get("package").isJsonPrimitive()
                        ? cfgObj.get("package").getAsString().replace('.', '/') : "";

                List<String> relMixins = new ArrayList<>();
                collectConfigSection(cfgObj, "mixins", relMixins);
                if (envType == EnvType.CLIENT) collectConfigSection(cfgObj, "client", relMixins);
                else if (envType == EnvType.SERVER) collectConfigSection(cfgObj, "server", relMixins);

                Set<String> candidateInternals = new LinkedHashSet<>();
                for (String rel : relMixins) {
                    candidateInternals.add((pkg.isEmpty() ? "" : pkg + "/") + rel.replace('.', '/'));
                }
                collectPreparedMixinInternals(cfg, candidateInternals);

                List<String> pendingMixinInternals = new ArrayList<>();
                for (String candidate : candidateInternals) {
                    if (processedConfigMixins.add(cfgName + "::" + candidate)) {
                        pendingMixinInternals.add(candidate);
                    }
                }
                if (pendingMixinInternals.isEmpty()) continue;

                configsScanned++;

                AdaptModels.Refmap refmap = AdaptModels.Refmap.empty();
                if (cfgObj.has("refmap") && cfgObj.get("refmap").isJsonPrimitive()) {
                    String rmPath = cfgObj.get("refmap").getAsString();
                    if (rmPath.startsWith("/")) rmPath = rmPath.substring(1);
                    String rmText = readColocatedOrClasspathText(cfgUrl, cl, rmPath);
                    if (rmText != null) {
                        try {
                            refmap = AdaptModels.Refmap.parse(rmText);
                        } catch (Throwable t) {
                            LOGGER.debug("Failed to parse refmap {} for {}: {}", rmPath, cfgName, t.toString());
                        }
                    }
                }

                for (String mixinInternal : pendingMixinInternals) {
                    String mixinDot = mixinInternal.replace('/', '.');
                    boolean existedInPatched = patchedClassesByDot.containsKey(mixinDot);
                    byte[] mixinBytes = existedInPatched ? patchedClassesByDot.get(mixinDot) : readClassBytes(cl, mixinInternal);
                    if (mixinBytes == null) continue;
                    mixinsScanned++;

                    byte[] rewritten = adaptMixinClassBytes(modId, cfgName, mixinBytes, refmap);
                    if (rewritten != null) {
                        synchronized (stateLock) {
                            adaptedMixinMeta.put(mixinDot, new MixinMeta(modId, cfgName, mixinInternal, mixinBytes, existedInPatched, refmap));
                            modifiedMixinInternals.add(mixinInternal);
                        }
                        patchedClassesByDot.put(mixinDot, rewritten);
                        if (isMixinAlreadyPrepared(mixinInternal)) {
                            reloadMixinInSponge(cfgName, mixinDot, rewritten);
                        }
                    }
                }
            }

            // Fixed-point coordination pass: if any Mixin was adapted against a method that was
            // subsequently reverted to vanilla by another Mixin's Layer A fallback (including coupled
            // changed_field fallbacks), re-adapt that Mixin from its original bytes skipping all
            // reverted methods so no adapted @At ever targets reverted vanilla bytecode.
            drainAndExitBatchPass();
            drainedCleanly = true;
        } finally {
            if (!drainedCleanly) {
                synchronized (stateLock) {
                    activeBatchDepth = Math.max(0, activeBatchDepth - 1);
                }
            }
        }

        report.writeIfConfigured();
        int newAdapted = report.adapted().size() - beforeAdapted;
        int newFallbacks = report.fallbacks().size() - beforeFallbacks;
        LOGGER.info(
                "[ArtynisAdapt] Scanned {} Fabric Mixin config(s) ({} mixin class(es)): adapted={}, fallbacks={} in {}ms (adapt={}, fallback={})",
                configsScanned, mixinsScanned, newAdapted, newFallbacks, System.currentTimeMillis() - t0,
                MixinAdaptationConfig.isAdaptEnabled(), MixinAdaptationConfig.isFallbackEnabled()
        );
    }

    private boolean hasStaleAdaptedMixinsLocked(Set<String> reverted) {
        if (reverted == null || reverted.isEmpty()) return false;
        for (Set<String> deps : mixinToAdaptedMethodKeys.values()) {
            for (String dep : deps) {
                if (reverted.contains(dep)) {
                    return true;
                }
            }
        }
        return false;
    }

    private void drainAndExitBatchPass() {
        while (true) {
            reconcileAdaptedWithFallbacks();
            synchronized (stateLock) {
                if (!pendingExternalReconcile && !hasStaleAdaptedMixinsLocked(fallbackManager.revertedMethods())) {
                    activeBatchDepth = Math.max(0, activeBatchDepth - 1);
                    return;
                }
                pendingExternalReconcile = false;
            }
        }
    }

    private void reconcileAdaptedWithFallbacks() {
        int maxRounds;
        synchronized (stateLock) {
            maxRounds = Math.max(16, adaptedMixinMeta.size() * 2 + 8);
        }
        for (int round = 0; round < maxRounds; round++) {
            Set<String> reverted = fallbackManager.revertedMethods();
            if (reverted.isEmpty()) return;

            List<String> staleMixins = new ArrayList<>();
            synchronized (stateLock) {
                for (Map.Entry<String, Set<String>> e : mixinToAdaptedMethodKeys.entrySet()) {
                    for (String dep : e.getValue()) {
                        if (reverted.contains(dep)) {
                            staleMixins.add(e.getKey());
                            break;
                        }
                    }
                }
            }
            if (staleMixins.isEmpty()) return;

            for (String mixinDot : staleMixins) {
                MixinMeta meta;
                synchronized (stateLock) {
                    meta = adaptedMixinMeta.get(mixinDot);
                    if (meta == null) continue;
                    mixinToAdaptedMethodKeys.remove(mixinDot);
                }
                report.removeAdaptedForMixin(mixinDot);
                if (meta.existedInPatched()) {
                    patchedClassesByDot.put(mixinDot, meta.origBytes());
                } else {
                    patchedClassesByDot.remove(mixinDot);
                }

                byte[] reAdapted = adaptMixinClassBytes(meta.modId(), meta.configName(), meta.origBytes(), meta.refmap());
                if (reAdapted != null) {
                    byte[] finalBytes = fallbackManager.applyPostAutoAdaptMixinReplays(meta.mixinInternal(), reAdapted);
                    patchedClassesByDot.put(mixinDot, finalBytes);
                    synchronized (stateLock) {
                        modifiedMixinInternals.add(meta.mixinInternal());
                    }
                    if (isMixinAlreadyPrepared(meta.mixinInternal())) {
                        reloadMixinInSponge(meta.configName(), mixinDot, finalBytes);
                    }
                    LOGGER.info("[ArtynisAdapt] Reconciled mixin {} (kept non-reverted adaptations only)", mixinDot);
                } else {
                    byte[] restoredBytes = fallbackManager.applyPostAutoAdaptMixinReplays(meta.mixinInternal(), meta.origBytes());
                    boolean hasPostAutoAdaptEdits = restoredBytes != meta.origBytes() && !Arrays.equals(restoredBytes, meta.origBytes());
                    if (meta.existedInPatched() || hasPostAutoAdaptEdits) {
                        patchedClassesByDot.put(mixinDot, restoredBytes);
                    } else {
                        patchedClassesByDot.remove(mixinDot);
                    }
                    synchronized (stateLock) {
                        adaptedMixinMeta.remove(mixinDot);
                        if (meta.existedInPatched() || hasPostAutoAdaptEdits) {
                            modifiedMixinInternals.add(meta.mixinInternal());
                        } else {
                            modifiedMixinInternals.remove(meta.mixinInternal());
                        }
                    }
                    if (isMixinAlreadyPrepared(meta.mixinInternal())) {
                        reloadMixinInSponge(meta.configName(), mixinDot, restoredBytes);
                    }
                    LOGGER.info("[ArtynisAdapt] Reverted mixin {} to original bytes after target method fallback", mixinDot);
                }
            }
        }
    }

    /**
     * Core unit-testable entry point: analyzes and adapts a single Mixin class byte array against
     * the paired vanilla/Forge target classes. Returns rewritten Mixin class bytes if modified,
     * or null if untouched.
     */
    public byte[] adaptMixinClassBytes(
            String modId,
            String configName,
            byte[] mixinBytes,
            AdaptModels.Refmap refmap
    ) {
        return adaptMixinClassBytesInternal(modId, configName, mixinBytes, refmap, 0);
    }

    private byte[] adaptMixinClassBytesInternal(
            String modId,
            String configName,
            byte[] mixinBytes,
            AdaptModels.Refmap refmap,
            int depth
    ) {
        ClassNode mixinCn = new ClassNode();
        new ClassReader(mixinBytes).accept(mixinCn, 0);

        AnnotationNode mixinAnn = AdaptModels.findAnnotation(
                mixinCn.visibleAnnotations, mixinCn.invisibleAnnotations, AdaptModels.MIXIN_DESC
        );
        if (mixinAnn == null) return null;

        Boolean clsRemapObj = (Boolean) AdaptModels.getAnnValue(mixinAnn, "remap");
        boolean defaultRemap = clsRemapObj == null || clsRemapObj;

        List<String> targetClasses = extractTargetClasses(mixinAnn, refmap, mixinCn.name, defaultRemap);
        if (targetClasses.isEmpty()) return null;

        // Fast skip: only inspect Mixins touching at least one Forge-patched class
        boolean touchesPatched = false;
        for (String t : targetClasses) {
            if (vanillaBytesByInter.containsKey(t)) {
                touchesPatched = true;
                break;
            }
        }
        if (!touchesPatched) return null;

        String mixinDot = mixinCn.name.replace('/', '.');

        // Step A: Detect broken @Accessor / @Shadow fields targeting Forge changed_fields
        if (MixinAdaptationConfig.isFallbackEnabled()) {
            checkChangedFieldAccessorsAndShadows(modId, mixinDot, mixinCn, targetClasses, refmap, defaultRemap);
        }

        boolean mixinModified = false;
        if (MixinAdaptationConfig.isAdaptEnabled()) {
            mixinModified = preserveForgeAddedMembersOverAccessors(
                    modId, configName, mixinDot, mixinCn, targetClasses
            );
        }
        Set<String> adaptedKeysForThisMixin = new LinkedHashSet<>();
        // Snapshot methods list so synthetic bridge methods added during adaptation are not re-scanned
        List<MethodNode> origMethods = new ArrayList<>(mixinCn.methods);

        for (MethodNode handlerMn : origMethods) {
            List<AnnotationNode> anns = AdaptModels.allAnnotations(handlerMn);
            for (AnnotationNode ann : anns) {
                String annType = AdaptModels.MIXIN_ANNS.get(ann.desc);
                if (annType == null) continue;
                if (io.github.lijiahua1024.rotcennoc.kernel.compat.CompatRuleEngine.isCompatRetargetedInjector(handlerMn, ann.desc)) {
                    continue;
                }

                boolean changed = processInjector(
                        modId, configName, mixinDot, mixinCn, handlerMn, ann, annType,
                        targetClasses, refmap, defaultRemap, adaptedKeysForThisMixin
                );
                if (changed) {
                    mixinModified = true;
                }
            }
        }

        // Intra-class reconciliation: if a later handler in this same Mixin triggered a Layer A
        // fallback on a method that an earlier handler had already adapted, discard the stale
        // adaptation and re-run cleanly once so reverted methods keep untouched original handlers.
        if (mixinModified && depth < 2) {
            boolean anyDepReverted = false;
            for (String dep : adaptedKeysForThisMixin) {
                if (fallbackManager.isMethodReverted(dep)) {
                    anyDepReverted = true;
                    break;
                }
            }
            if (anyDepReverted) {
                report.removeAdaptedForMixin(mixinDot);
                synchronized (stateLock) {
                    mixinToAdaptedMethodKeys.remove(mixinDot);
                }
                return adaptMixinClassBytesInternal(modId, configName, mixinBytes, refmap, depth + 1);
            }
        }

        if (!mixinModified) {
            synchronized (stateLock) {
                mixinToAdaptedMethodKeys.remove(mixinDot);
            }
            return null;
        }
        synchronized (stateLock) {
            mixinToAdaptedMethodKeys.put(mixinDot, Set.copyOf(adaptedKeysForThisMixin));
        }
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        mixinCn.accept(cw);
        return cw.toByteArray();
    }

    /**
     * When a Fabric mixin's @Accessor/@Invoker would generate a method with the same name and
     * descriptor as a Forge-added method on the target (or its hierarchy), keep the Forge
     * implementation: convert the accessor/invoker into @Shadow so Mixin attaches to the existing
     * Forge method instead of merging an overriding generated method.
     */
    private boolean preserveForgeAddedMembersOverAccessors(
            String modId,
            String configName,
            String mixinDot,
            ClassNode mixinCn,
            List<String> targetClasses
    ) {
        if (manifest == null || mixinCn.methods == null || mixinCn.methods.isEmpty()) return false;
        Map<String, String> forgeAdded = new HashMap<>();
        for (String targetInter : targetClasses) {
            Deque<String> q = new ArrayDeque<>();
            Set<String> seen = new HashSet<>();
            q.add(targetInter);
            while (!q.isEmpty()) {
                String cur = q.poll();
                if (!seen.add(cur)) continue;
                PatchManifest.ClassPatch cp = manifest.classesByInter().get(cur);
                if (cp != null) {
                    for (PatchManifest.MethodEntry me : cp.methods()) {
                        if (!"add".equals(me.action())) continue;
                        if ("<init>".equals(me.inter()) || "<clinit>".equals(me.inter())) continue;
                        forgeAdded.putIfAbsent(me.inter() + me.descInter(), cur + "#" + me.inter() + me.descInter());
                    }
                }
                List<String> parents = hierarchyParents.get(cur);
                if (parents != null) q.addAll(parents);
            }
        }
        if (forgeAdded.isEmpty()) return false;
        boolean modified = false;
        for (MethodNode mn : new ArrayList<>(mixinCn.methods)) {
            AnnotationNode acc = AdaptModels.findAnnotation(mn.visibleAnnotations, mn.invisibleAnnotations, AdaptModels.ACCESSOR_DESC);
            AnnotationNode inv = AdaptModels.findAnnotation(mn.visibleAnnotations, mn.invisibleAnnotations, AdaptModels.INVOKER_DESC);
            AnnotationNode special = acc != null ? acc : inv;
            if (special == null) continue;
            String ownerSig = forgeAdded.get(mn.name + mn.desc);
            if (ownerSig == null) continue;
            boolean removed = removeAnnotationNode(mn.visibleAnnotations, special)
                    | removeAnnotationNode(mn.invisibleAnnotations, special);
            if (!removed) continue;
            AnnotationNode shadow = new AnnotationNode(AdaptModels.SHADOW_DESC);
            shadow.values = new ArrayList<>();
            shadow.values.add("remap");
            shadow.values.add(Boolean.FALSE);
            if (mn.visibleAnnotations == null) mn.visibleAnnotations = new ArrayList<>();
            mn.visibleAnnotations.add(shadow);
            // Mixin classifies an interface mixin as Variant.ACCESSOR only while every method is an
            // accessor or synthetic; keep that variant so class targets stay valid after the
            // @Accessor -> @Shadow conversion (shadow methods are stripped, not merged).
            if ((mixinCn.access & Opcodes.ACC_INTERFACE) != 0) {
                mn.access |= Opcodes.ACC_SYNTHETIC;
            }
            modified = true;
            String kind = acc != null ? "@Accessor" : "@Invoker";
            String detail = kind + " " + mn.name + mn.desc + " collides with Forge-added " + ownerSig
                    + "; kept Forge implementation via @Shadow";
            int hash = ownerSig.indexOf('#');
            report.addAdapted(new AdaptModels.AdaptedRecord(
                    modId, configName, mixinDot, mn.name, mn.desc, mn.name, mn.desc,
                    hash > 0 ? ownerSig.substring(0, hash) : ownerSig, mn.name + mn.desc,
                    "R7_FORGE_ADDED_MEMBER_SHADOW", detail, ""
            ));
            LOGGER.info("[ArtynisAdapt] Preserved Forge-added method over {} in {}: {}", kind, mixinDot, detail);
        }
        return modified;
    }

    private static boolean removeAnnotationNode(List<AnnotationNode> annotations, AnnotationNode target) {
        if (annotations == null) return false;
        boolean removed = false;
        for (Iterator<AnnotationNode> it = annotations.iterator(); it.hasNext();) {
            if (it.next() == target) {
                it.remove();
                removed = true;
            }
        }
        return removed;
    }

    private void checkChangedFieldAccessorsAndShadows(
            String modId,
            String mixinDot,
            ClassNode mixinCn,
            List<String> targetClasses,
            AdaptModels.Refmap refmap,
            boolean defaultRemap
    ) {
        if (manifest == null) return;
        for (String targetInter : targetClasses) {
            PatchManifest.ClassPatch cp = manifest.classesByInter().get(targetInter);
            if (cp == null || cp.changedFields().isEmpty()) continue;

            Map<String, PatchManifest.FieldEntry> activeChanged = new HashMap<>();
            for (PatchManifest.FieldEntry fe : cp.changedFields()) {
                if ("replace".equals(fe.action())) activeChanged.put(fe.inter(), fe);
            }
            if (activeChanged.isEmpty()) continue;

            // Check @Shadow fields
            if (mixinCn.fields != null) {
                for (FieldNode fn : mixinCn.fields) {
                    AnnotationNode sh = AdaptModels.findAnnotation(fn.visibleAnnotations, fn.invisibleAnnotations, AdaptModels.SHADOW_DESC);
                    if (sh == null) continue;
                    String mapped = refmap.remap(mixinCn.name, fn.name + ":" + fn.desc);
                    AdaptModels.TargetMember tm = AdaptModels.parseTargetSelector(mapped);
                    String fname = tm != null && tm.name != null ? tm.name : fn.name;
                    PatchManifest.FieldEntry fe = activeChanged.get(fname);
                    if (fe != null && fe.vanillaDescInter().equals(fn.desc) && !fe.forgeDescInter().equals(fn.desc)) {
                        fallbackManager.revertChangedFieldAndCoupledMethods(
                                "PRE_MIXIN", modId, mixinDot, targetInter, fe.inter(),
                                "@Shadow field descriptor mismatch (" + fe.vanillaDescInter() + " vs Forge " + fe.forgeDescInter() + ")"
                        );
                    }
                }
            }

            // Check @Accessor methods
            if (mixinCn.methods != null) {
                for (MethodNode mn : mixinCn.methods) {
                    AnnotationNode acc = AdaptModels.findAnnotation(mn.visibleAnnotations, mn.invisibleAnnotations, AdaptModels.ACCESSOR_DESC);
                    if (acc == null) continue;
                    String rawVal = (String) AdaptModels.getAnnValue(acc, "value");
                    String fieldHint = null;
                    if (rawVal != null && !rawVal.isEmpty()) {
                        String mapped = defaultRemap ? refmap.remap(mixinCn.name, rawVal) : rawVal;
                        AdaptModels.TargetMember tm = AdaptModels.parseTargetSelector(mapped);
                        fieldHint = tm != null && tm.name != null ? tm.name : mapped;
                    } else {
                        String mapped = defaultRemap ? refmap.remap(mixinCn.name, mn.name + mn.desc) : (mn.name + mn.desc);
                        if (!mapped.equals(mn.name + mn.desc)) {
                            AdaptModels.TargetMember tm = AdaptModels.parseTargetSelector(mapped);
                            if (tm != null) fieldHint = tm.name;
                        }
                    }
                    // Also check getter/setter descriptor against changed fields in targetInter
                    Type retType = Type.getReturnType(mn.desc);
                    Type[] argTypes = Type.getArgumentTypes(mn.desc);
                    String expectedDesc = (argTypes.length == 0 && retType.getSort() != Type.VOID)
                            ? retType.getDescriptor()
                            : (argTypes.length == 1 && retType.getSort() == Type.VOID ? argTypes[0].getDescriptor() : null);

                    for (PatchManifest.FieldEntry fe : activeChanged.values()) {
                        boolean nameMatch = fe.inter().equals(fieldHint)
                                || (fieldHint != null && fieldHint.equalsIgnoreCase(fe.srg()))
                                || (fieldHint == null && expectedDesc != null && expectedDesc.equals(fe.vanillaDescInter())
                                && activeChanged.size() == 1);
                        if (nameMatch && expectedDesc != null && expectedDesc.equals(fe.vanillaDescInter())
                                && !fe.forgeDescInter().equals(expectedDesc)) {
                            fallbackManager.revertChangedFieldAndCoupledMethods(
                                    "PRE_MIXIN", modId, mixinDot, targetInter, fe.inter(),
                                    "@Accessor " + mn.name + " expects vanilla field " + fe.inter() + ":" + fe.vanillaDescInter()
                                            + " (Forge changed to " + fe.forgeDescInter() + ")"
                            );
                        }
                    }
                }
            }
        }
    }


    private boolean isSatisfiedBySiblingGroupMember(
            ClassNode mixinCn,
            MethodNode handlerMn,
            List<String> targetClasses,
            AdaptModels.Refmap refmap,
            boolean defaultRemap
    ) {
        if (mixinCn == null || mixinCn.methods == null || handlerMn == null
                || targetClasses == null || targetClasses.isEmpty()) {
            return false;
        }
        AnnotationNode groupAnn = AdaptModels.findAnnotation(
                handlerMn.visibleAnnotations, handlerMn.invisibleAnnotations, GROUP_DESC
        );
        if (groupAnn == null) return false;
        String rawName = (String) AdaptModels.getAnnValue(groupAnn, "name");
        String groupName = (rawName == null || rawName.isEmpty()) ? "" : rawName;

        List<ClassNode> forgeTargetNodes = new ArrayList<>();
        for (String targetInter : targetClasses) {
            ClassNode fcn = getCurrentForgeClassNode(targetInter);
            if (fcn != null) {
                forgeTargetNodes.add(fcn);
            }
        }
        if (forgeTargetNodes.isEmpty()) return false;

        for (ClassNode fcn : forgeTargetNodes) {
            boolean satisfiedOnFcn = false;
            for (MethodNode otherMn : mixinCn.methods) {
                if (otherMn == null || otherMn == handlerMn) continue;
                AnnotationNode otherGroup = AdaptModels.findAnnotation(
                        otherMn.visibleAnnotations, otherMn.invisibleAnnotations, GROUP_DESC
                );
                if (otherGroup == null) continue;
                String otherRawName = (String) AdaptModels.getAnnValue(otherGroup, "name");
                String otherGroupName = (otherRawName == null || otherRawName.isEmpty()) ? "" : otherRawName;
                if (!groupName.equals(otherGroupName)) continue;

                for (AnnotationNode otherInj : AdaptModels.allAnnotations(otherMn)) {
                    String otherAnnType = AdaptModels.MIXIN_ANNS.get(otherInj.desc);
                    if (otherAnnType == null) continue;
                    Boolean omRemapObj = (Boolean) AdaptModels.getAnnValue(otherInj, "remap");
                    boolean omRemap = omRemapObj != null ? omRemapObj : defaultRemap;
                    List<String> otherSels = extractRawTargetMethods(
                            otherInj, otherAnnType, otherMn, refmap, mixinCn.name, omRemap
                    );
                    for (String sel : otherSels) {
                        List<MethodNode> fms = AdaptModels.resolveTargetMethods(
                                fcn, sel, "@Overwrite".equals(otherAnnType) ? otherMn.desc : null
                        );
                        for (MethodNode fmn : fms) {
                            if (validateAdaptedOnTarget(
                                    otherMn, otherInj, otherAnnType, fcn, fmn, refmap, mixinCn.name, defaultRemap
                            )) {
                                satisfiedOnFcn = true;
                                break;
                            }
                        }
                        if (satisfiedOnFcn) break;
                    }
                    if (satisfiedOnFcn) break;
                }
                if (satisfiedOnFcn) break;
            }
            if (!satisfiedOnFcn) {
                return false;
            }
        }
        return true;
    }

    private boolean processInjector(
            String modId,
            String configName,
            String mixinDot,
            ClassNode mixinCn,
            MethodNode handlerMn,
            AnnotationNode injectorAnn,
            String annType,
            List<String> targetClasses,
            AdaptModels.Refmap refmap,
            boolean defaultRemap,
            Set<String> adaptedKeysOut
    ) {
        if (isSatisfiedBySiblingGroupMember(mixinCn, handlerMn, targetClasses, refmap, defaultRemap)) {
            return false;
        }

        Boolean mRemapObj = (Boolean) AdaptModels.getAnnValue(injectorAnn, "remap");
        boolean mRemap = mRemapObj != null ? mRemapObj : defaultRemap;

        List<String> rawMethods = extractRawTargetMethods(injectorAnn, annType, handlerMn, refmap, mixinCn.name, mRemap);
        if (rawMethods.isEmpty()) return false;

        Set<String> activeConflicts = manifest != null ? manifest.activeConflictMethods() : Collections.emptySet();

        // Collect all (targetInter, vanillaCn, forgeCn, vanillaMn, forgeMn) pairs that are Forge-modified out-of-list
        List<TargetMatch> modifiedMatches = new ArrayList<>();
        int unmodifiedClassMatches = 0;

        for (String targetInter : targetClasses) {
            ClassNode vcn = getVanillaClassNode(targetInter);
            ClassNode fcn = getCurrentForgeClassNode(targetInter);
            if (vcn == null || fcn == null) {
                // Non-Forge-patched target class in a multi-target mixin
                unmodifiedClassMatches++;
                continue;
            }
            for (String sel : rawMethods) {
                List<MethodNode> vms = AdaptModels.resolveTargetMethods(vcn, sel, "@Overwrite".equals(annType) ? handlerMn.desc : null);
                for (MethodNode vmn : vms) {
                    String sig = vmn.name + vmn.desc;
                    String mKey = targetInter + "#" + sig;
                    if (activeConflicts.contains(mKey)) continue;
                    // Never adapt an injector targeting a method already reverted to vanilla!
                    if (fallbackManager.isMethodReverted(mKey)) continue;
                    MethodNode fmn = AdaptModels.findMethod(fcn, vmn.name, vmn.desc);
                    boolean methodChanged = (fmn == null) || !AdaptModels.sameInsnList(vmn, fmn);
                    // Also check if overload count increased in Forge (Rule 3B)
                    boolean overloadExpanded = AdaptModels.resolveTargetMethods(fcn, sel, null).size() > vms.size();
                    if (methodChanged || overloadExpanded) {
                        modifiedMatches.add(new TargetMatch(targetInter, vcn, fcn, vmn, fmn));
                    }
                }
            }
        }

        if (modifiedMatches.isEmpty()) return false;

        // Deduplicate by (targetInter, vmn sig)
        Map<String, TargetMatch> uniqueMatches = new LinkedHashMap<>();
        for (TargetMatch tm : modifiedMatches) {
            uniqueMatches.putIfAbsent(tm.targetInter() + "#" + tm.vmn().name + tm.vmn().desc, tm);
        }
        List<TargetMatch> targets = new ArrayList<>(uniqueMatches.values());

        // Check if any target is actually conflicting (BROKEN, POSITION_SHIFTED, OVERWRITE, or OVERLOAD_EXPANDED)
        boolean anyConflict = false;
        for (TargetMatch tm : targets) {
            String status = quickDiagnose(tm.vcn(), tm.fcn(), tm.vmn(), tm.fmn(), injectorAnn, annType, handlerMn, refmap, mixinCn.name, mRemap);
            if (!"OK".equals(status)) {
                anyConflict = true;
                break;
            }
        }
        if (!anyConflict) return false;

        // Multi-target guard: if this mixin targets both an unmodified class AND a Forge-modified class,
        // rewriting the shared annotation could break the unmodified class -> let fallback revert the modified target only.
        if (unmodifiedClassMatches > 0) {
            triggerFallbackForBrokenTargets(modId, mixinDot, targets, injectorAnn, annType, handlerMn, refmap, mixinCn.name, mRemap);
            return false;
        }

        // If adaptation is disabled, go straight to Layer A fallback (when enabled)
        if (!MixinAdaptationConfig.isAdaptEnabled()) {
            triggerFallbackForBrokenTargets(modId, mixinDot, targets, injectorAnn, annType, handlerMn, refmap, mixinCn.name, mRemap);
            return false;
        }

        // Atomic transactional probe on a clone of mixinCn BEFORE mutating the real mixinCn,
        // so failed or partial rule chains (including LVT post-validation failures) never leave
        // corrupted annotations or orphan bridge methods on mixinCn!
        TargetMatch primary = targets.get(0);
        if (primary.fmn() == null) {
            triggerFallbackForBrokenTargets(modId, mixinDot, targets, injectorAnn, annType, handlerMn, refmap, mixinCn.name, mRemap);
            return false;
        }
        ClassNode probeCn = cloneClassNode(mixinCn);
        MethodNode probeMn = findSameMethod(probeCn, handlerMn);
        AnnotationNode probeAnn = findMatchingAnnotation(probeMn, injectorAnn);
        if (probeMn == null || probeAnn == null) {
            triggerFallbackForBrokenTargets(modId, mixinDot, targets, injectorAnn, annType, handlerMn, refmap, mixinCn.name, mRemap);
            return false;
        }
        ChainResult probeRes = runRuleChain(
                probeCn, probeMn, probeAnn, annType,
                primary.vcn(), primary.fcn(), primary.vmn(), primary.fmn(), refmap, defaultRemap
        );
        if (probeRes == null) {
            triggerFallbackForBrokenTargets(modId, mixinDot, targets, injectorAnn, annType, handlerMn, refmap, mixinCn.name, mRemap);
            return false;
        }
        for (int i = 1; i < targets.size(); i++) {
            TargetMatch other = targets.get(i);
            if (other.fmn() == null || !validateAdaptedOnTarget(
                    probeRes.effectiveHandler(), probeRes.effectiveAnn(), probeRes.effectiveAnnType(),
                    other.fcn(), other.fmn(), refmap, mixinCn.name, defaultRemap)) {
                triggerFallbackForBrokenTargets(modId, mixinDot, targets, injectorAnn, annType, handlerMn, refmap, mixinCn.name, mRemap);
                return false;
            }
        }

        // Probe succeeded cleanly on all targets -> commit rule chain on real mixinCn
        String origHandlerName = handlerMn.name;
        String origHandlerDesc = handlerMn.desc;

        ChainResult res = runRuleChain(
                mixinCn, handlerMn, injectorAnn, annType,
                primary.vcn(), primary.fcn(), primary.vmn(), primary.fmn(), refmap, defaultRemap
        );
        if (res == null) {
            triggerFallbackForBrokenTargets(modId, mixinDot, targets, injectorAnn, annType, handlerMn, refmap, mixinCn.name, mRemap);
            return false;
        }

        // Inject optional execution tracer hook into the effective adapted handler method (for Criterion 4)
        String ruleIdStr = String.join("+", res.ruleIds());
        String primaryTargetDot = primary.targetInter().replace('/', '.');
        String traceId = modId + "|" + mixinDot + "#" + origHandlerName + "|" + primaryTargetDot + "|" + ruleIdStr;
        if (MixinAdaptationConfig.isTracingEnabled()) {
            ArtynisAdaptRuntime.registerAdapted(traceId);
            injectTraceSafe(res.effectiveHandler(), traceId);
        }

        for (TargetMatch tm : targets) {
            String tDot = tm.targetInter().replace('/', '.');
            String tSig = tm.vmn().name + tm.vmn().desc;
            adaptedKeysOut.add(tm.targetInter() + "#" + tSig);
            report.addAdapted(new AdaptModels.AdaptedRecord(
                    modId, configName, mixinDot,
                    origHandlerName, origHandlerDesc,
                    res.effectiveHandler().name, res.effectiveHandler().desc,
                    tDot, tSig, ruleIdStr, res.detail(), traceId
            ));
            LOGGER.info(
                    "[ArtynisAdapt] ADAPTED rule={} mod={} mixin={} handler={} target={}#{} detail={}",
                    ruleIdStr, modId, mixinDot, origHandlerName, tDot, tSig, res.detail()
            );
        }
        return true;
    }

    private record ChainResult(
            List<String> ruleIds,
            String detail,
            MethodNode effectiveHandler,
            AnnotationNode effectiveAnn,
            String effectiveAnnType
    ) {}

    private ChainResult runRuleChain(
            ClassNode mixinCn,
            MethodNode handlerMn,
            AnnotationNode injectorAnn,
            String annType,
            ClassNode vanillaCn,
            ClassNode forgeCn,
            MethodNode vanillaMn,
            MethodNode forgeMn,
            AdaptModels.Refmap refmap,
            boolean defaultRemap
    ) {
        if ("@Overwrite".equals(annType) || "@WrapMethod".equals(annType)) return null;

        // Snapshot original vanilla anchor index BEFORE any @At rewrite (needed for chained Rule 4)
        Boolean mRemapObj = (Boolean) AdaptModels.getAnnValue(injectorAnn, "remap");
        boolean initRemap = mRemapObj != null ? mRemapObj : defaultRemap;
        int vOrigRawIdx = firstVanillaMatchIdx(vanillaMn, injectorAnn, annType, handlerMn, refmap, mixinCn.name, initRemap);
        String origAtVal = firstAtValue(injectorAnn, refmap, mixinCn.name, initRemap);
        String origShift = firstAtShift(injectorAnn, refmap, mixinCn.name, initRemap);

        List<String> firedRules = new ArrayList<>();
        StringBuilder details = new StringBuilder();
        MethodNode curHandler = handlerMn;
        AnnotationNode curAnn = injectorAnn;
        String curAnnType = annType;
        MethodNode curForgeMn = forgeMn;
        BytecodeAligner aligner = new BytecodeAligner(vanillaCn.name, vanillaMn, curForgeMn, hierarchyParents);

        // Rule 5: @Slice boundary retargeting (must run first so inner @At/@Constant sees valid slice!)
        AdaptModels.RuleOutcome r5 = Rule5SliceBoundaryRetarget.apply(
                mixinCn, curHandler, curAnn, curAnnType, aligner, refmap, defaultRemap
        );
        if (r5 != null) {
            firedRules.add(r5.ruleId());
            appendDetail(details, r5.detail());
        }

        // Rule 3: Thin delegate redirect & overload disambiguation
        AdaptModels.RuleOutcome r3 = Rule3DelegateAndOverload.apply(
                mixinCn, curHandler, curAnn, curAnnType, vanillaCn, forgeCn, vanillaMn, curForgeMn, refmap, defaultRemap
        );
        if (r3 != null) {
            firedRules.add(r3.ruleId());
            appendDetail(details, r3.detail());
            curHandler = findMethodByNameDesc(mixinCn, r3.effectiveHandlerName(), r3.effectiveHandlerDesc(), curHandler);
            curAnn = findInjectorAnnOnMethod(curHandler, curAnn);
            // If redirected to a delegate method, switch curForgeMn & aligner to that delegate
            Object mVal = AdaptModels.getAnnValue(curAnn, "method");
            String newSig = (mVal instanceof List<?> l && l.size() == 1) ? String.valueOf(l.get(0))
                    : (mVal instanceof String s ? s : null);
            if (newSig != null && newSig.contains("(")) {
                int p = newSig.indexOf('(');
                MethodNode delMn = AdaptModels.findMethod(forgeCn, newSig.substring(0, p), newSig.substring(p));
                if (delMn != null && delMn != curForgeMn) {
                    curForgeMn = delMn;
                    aligner = new BytecodeAligner(vanillaCn.name, vanillaMn, curForgeMn, hierarchyParents);
                }
            }
        }

        // Rule 1: Same-site INVOKE/FIELD retargeting (with optional bridge for @WrapOperation/@Redirect/etc.)
        AdaptModels.RuleOutcome r1 = Rule1InvokeSameSiteRetarget.apply(
                mixinCn, curHandler, curAnn, curAnnType, aligner, refmap, defaultRemap, mixinExtrasAvailable
        );
        if (r1 != null) {
            firedRules.add(r1.ruleId());
            appendDetail(details, r1.detail());
            curHandler = findMethodByNameDesc(mixinCn, r1.effectiveHandlerName(), r1.effectiveHandlerDesc(), curHandler);
            curAnn = findInjectorAnnOnMethod(curHandler, curAnn);
        }

        // Rule 2: Ordinal shift / match count / RETURN count alignment
        AdaptModels.RuleOutcome r2 = Rule2OrdinalAndCountAlign.apply(
                mixinCn, curHandler, curAnn, curAnnType, aligner, refmap, defaultRemap
        );
        if (r2 != null) {
            firedRules.add(r2.ruleId());
            appendDetail(details, r2.detail());
        }

        // Rule 6: @ModifyConstant -> MixinExtras @ModifyExpressionValue (or @ModifyArg for String concat)
        AdaptModels.RuleOutcome r6 = Rule6ConstantToExpr.apply(
                mixinCn, curHandler, curAnn, curAnnType, aligner, refmap, defaultRemap, mixinExtrasAvailable
        );
        if (r6 != null) {
            firedRules.add(r6.ruleId());
            appendDetail(details, r6.detail());
            curHandler = findMethodByNameDesc(mixinCn, r6.effectiveHandlerName(), r6.effectiveHandlerDesc(), curHandler);
            AnnotationNode newMev = AdaptModels.findAnnotation(curHandler.visibleAnnotations, curHandler.invisibleAnnotations, AdaptModels.ME_MODIFY_EXPR_DESC);
            AnnotationNode newMa = AdaptModels.findAnnotation(curHandler.visibleAnnotations, curHandler.invisibleAnnotations, AdaptModels.MODIFY_ARG_DESC);
            if (newMev != null) {
                curAnn = newMev;
                curAnnType = "@ModifyExpressionValue";
            } else if (newMa != null) {
                curAnn = newMa;
                curAnnType = "@ModifyArg";
            }
        }

        // Rule 4: LocalCapture -> @Local bridge and @ModifyVariable / @Local slot pinning
        Boolean curRemapObj = (Boolean) AdaptModels.getAnnValue(curAnn, "remap");
        boolean curRemap = curRemapObj != null ? curRemapObj : defaultRemap;
        int fCurRawIdx = firstForgeMatchIdx(curForgeMn, curAnn, curAnnType, curHandler, refmap, mixinCn.name, curRemap);
        if (vOrigRawIdx >= 0 && fCurRawIdx >= 0) {
            AdaptModels.RuleOutcome r4 = Rule4LocalCaptureAndLvt.apply(
                    mixinCn, curHandler, curAnn, curAnnType, aligner, refmap, defaultRemap, mixinExtrasAvailable,
                    vOrigRawIdx, fCurRawIdx, origAtVal, origShift
            );
            if (r4 != null) {
                firedRules.add(r4.ruleId());
                appendDetail(details, r4.detail());
                curHandler = findMethodByNameDesc(mixinCn, r4.effectiveHandlerName(), r4.effectiveHandlerDesc(), curHandler);
                curAnn = findInjectorAnnOnMethod(curHandler, curAnn);
            }
        }

        if (firedRules.isEmpty()) return null;

        // Post-validation: ensure the adapted annotation AND LVT/LocalCapture resolve cleanly on curForgeMn!
        if (!validateAdaptedOnTarget(curHandler, curAnn, curAnnType, forgeCn, curForgeMn, refmap, mixinCn.name, defaultRemap)
                || isAdaptedModifyVarStoreOverwritten(vanillaMn, curForgeMn, curHandler, curAnn, curAnnType, refmap, mixinCn.name, defaultRemap)) {
            return null;
        }
        return new ChainResult(firedRules, details.toString(), curHandler, curAnn, curAnnType);
    }

    private record TargetMatch(String targetInter, ClassNode vcn, ClassNode fcn, MethodNode vmn, MethodNode fmn) {}

    private void triggerFallbackForBrokenTargets(
            String modId,
            String mixinDot,
            List<TargetMatch> targetMatches,
            AnnotationNode injectorAnn,
            String annType,
            MethodNode handlerMn,
            AdaptModels.Refmap refmap,
            String mixinInternal,
            boolean remap
    ) {
        if (!MixinAdaptationConfig.isFallbackEnabled()) return;
        for (TargetMatch tm : targetMatches) {
            String diag = quickDiagnose(tm.vcn(), tm.fcn(), tm.vmn(), tm.fmn(), injectorAnn, annType, handlerMn, refmap, mixinInternal, remap);
            if (diag.startsWith("BROKEN:") || "OVERWRITE".equals(diag)) {
                fallbackManager.revertMethodToVanilla(
                        "PRE_MIXIN", modId, mixinDot, tm.targetInter(), tm.vmn().name + tm.vmn().desc,
                        "unadaptable " + annType + " (" + diag + ")"
                );
            }
        }
    }

    private String quickDiagnose(
            ClassNode vcn,
            ClassNode fcn,
            MethodNode vmn,
            MethodNode fmn,
            AnnotationNode ann,
            String annType,
            MethodNode handlerMn,
            AdaptModels.Refmap refmap,
            String mixinInternal,
            boolean remap
    ) {
        if ("@Overwrite".equals(annType)) return "OVERWRITE";
        if ("@WrapMethod".equals(annType)) return "OK";
        if (fmn == null) return "BROKEN:METHOD_REMOVED";

        // Check overload expansion (Rule 3B)
        Object mObj = AdaptModels.getAnnValue(ann, "method");
        List<String> rawSels = new ArrayList<>();
        if (mObj instanceof String s) rawSels.add(s);
        else if (mObj instanceof List<?> l) for (Object o : l) rawSels.add(String.valueOf(o));
        Set<String> vMatched = new HashSet<>(), fMatched = new HashSet<>();
        for (String r : rawSels) {
            String sel = remap ? refmap.remap(mixinInternal, r) : r;
            for (MethodNode m : AdaptModels.resolveTargetMethods(vcn, sel, null)) vMatched.add(m.name + m.desc);
            for (MethodNode m : AdaptModels.resolveTargetMethods(fcn, sel, null)) fMatched.add(m.name + m.desc);
        }
        if (!vMatched.isEmpty() && fMatched.size() > vMatched.size()) {
            return "SHIFTED:OVERLOAD_EXPANDED";
        }

        Map<String, AdaptModels.SliceSpec> slices = AdaptModels.parseSlices(ann, refmap, mixinInternal, remap);

        if ("@ModifyConstant".equals(annType)) {
            List<AdaptModels.ConstantSpec> csList = new ArrayList<>();
            Object cObj = AdaptModels.getAnnValue(ann, "constant");
            if (cObj instanceof AnnotationNode can) csList.add(AdaptModels.parseConstant(can));
            else if (cObj instanceof List<?> l) for (Object o : l) if (o instanceof AnnotationNode can) csList.add(AdaptModels.parseConstant(can));
            for (AdaptModels.ConstantSpec cs : csList) {
                int[] vr = AdaptModels.resolveSliceRange(vmn, slices.get(cs.sliceId));
                int[] fr = AdaptModels.resolveSliceRange(fmn, slices.get(cs.sliceId));
                if (vr == null || fr == null || vr[0] < 0) continue;
                if (fr[0] < 0) return "BROKEN:SLICE_DISAPPEARED";
                List<Integer> vm = AdaptModels.findConstantMatches(vmn, cs, vr[0], vr[1]);
                List<Integer> fm = AdaptModels.findConstantMatches(fmn, cs, fr[0], fr[1]);
                if (vm == null || fm == null || vm.isEmpty()) continue;
                if (fm.isEmpty()) return "BROKEN:CONSTANT_DISAPPEARED";
                if (cs.ordinal >= 0 && cs.ordinal >= fm.size()) return "BROKEN:CONSTANT_ORDINAL_OOB";
                if (vm.size() != fm.size()) return "SHIFTED:CONSTANT_COUNT";
            }
            return "OK";
        }

        List<AdaptModels.AtSpec> ats = AdaptModels.parseAts(ann, refmap, mixinInternal, remap);
        if ("@ModifyReturnValue".equals(annType) && ats.isEmpty()) {
            AdaptModels.AtSpec retAt = new AdaptModels.AtSpec();
            retAt.value = "RETURN";
            ats.add(retAt);
        }

        boolean capturesLocals = false;
        if ("@Inject".equals(annType)) {
            Object locObj = AdaptModels.getAnnValue(ann, "locals");
            if (locObj instanceof String[] arr && arr.length == 2 && !"NO_CAPTURE".equals(arr[1])) {
                capturesLocals = true;
            }
        }
        boolean hasLocalAnns = hasAnyLocalParamAnn(handlerMn);
        boolean needFrames = capturesLocals || "@ModifyVariable".equals(annType) || hasLocalAnns;
        Frame<BasicValue>[] vFrames = null, fFrames = null;

        String deferredShift = null;
        if (Rule3DelegateAndOverload.isBypassedThinConstructorInject(fcn, vmn, fmn, annType, ats)) {
            deferredShift = "SHIFTED:THIN_DELEGATE_BYPASSED";
        }
        for (AdaptModels.AtSpec at : ats) {
            int[] vr = AdaptModels.resolveSliceRange(vmn, slices.get(at.sliceId));
            int[] fr = AdaptModels.resolveSliceRange(fmn, slices.get(at.sliceId));
            if (vr == null || fr == null || vr[0] < 0) continue;
            if (fr[0] < 0) return "BROKEN:SLICE_DISAPPEARED";

            if (needFrames) {
                if (vFrames == null) vFrames = BytecodeAligner.analyzeFrames(vcn.name, vmn, hierarchyParents);
                if (fFrames == null) fFrames = BytecodeAligner.analyzeFrames(fcn.name, fmn, hierarchyParents);
            }
            List<Integer> vm = AdaptModels.findAtMatches(vmn, at, vr[0], vr[1], annType, handlerMn, ann, vFrames);
            List<Integer> fm = AdaptModels.findAtMatches(fmn, at, fr[0], fr[1], annType, handlerMn, ann, fFrames);
            if (vm == null || fm == null || vm.isEmpty()) continue;
            if (fm.isEmpty()) return "BROKEN:TARGET_DISAPPEARED";
            if (at.ordinal >= 0 && at.ordinal >= fm.size()) return "BROKEN:ORDINAL_OOB";
            if (!"HEAD".equals(at.value) && !"TAIL".equals(at.value) && vm.size() != fm.size()) {
                if (vm.size() > fm.size() && at.ordinal >= 0 && at.ordinal < vm.size()
                        && ("RETURN".equals(at.value) || "INVOKE".equals(at.value) || "INVOKE_ASSIGN".equals(at.value) || "FIELD".equals(at.value))) {
                    BytecodeAligner al = new BytecodeAligner(vcn.name, vmn, fmn, hierarchyParents);
                    int[] mapped = al.alignOccurrences(vm, fm, "RETURN".equals(at.value));
                    if (mapped[at.ordinal] < 0) {
                        return "RETURN".equals(at.value) ? "BROKEN:RETURN_REMOVED" : "BROKEN:TARGET_PARTIAL_DISAPPEARED";
                    }
                }
                if (isBrokenTargetSiteCountChange(annType, at, vm.size(), fm.size())) {
                    return "BROKEN:TARGET_SITE_COUNT_CHANGED";
                }
                if (deferredShift == null) deferredShift = "SHIFTED:COUNT_CHANGED";
            }
            if (isModifyVarStoreOverwrittenInForge(vmn, fmn, annType, at, vm, fm)) {
                return "BROKEN:MODIFY_VAR_STORE_OVERWRITTEN";
            }

            if (needFrames) {
                if (vFrames == null) vFrames = BytecodeAligner.analyzeFrames(vcn.name, vmn, hierarchyParents);
                if (fFrames == null) fFrames = BytecodeAligner.analyzeFrames(fcn.name, fmn, hierarchyParents);
                if (vFrames == null || fFrames == null) continue;
                int vIdx = (at.ordinal >= 0 && at.ordinal < vm.size()) ? vm.get(at.ordinal) : vm.get(0);
                int fIdx = (at.ordinal >= 0 && at.ordinal < fm.size()) ? fm.get(at.ordinal) : fm.get(0);
                // If counts changed and we have an ordinal, align to the mapped Forge occurrence for LVT check!
                if (vm.size() != fm.size() && at.ordinal >= 0 && at.ordinal < vm.size()) {
                    BytecodeAligner al = new BytecodeAligner(vcn.name, vmn, fmn, hierarchyParents);
                    int[] mapped = al.alignOccurrences(vm, fm, "RETURN".equals(at.value));
                    if (mapped[at.ordinal] >= 0 && mapped[at.ordinal] < fm.size()) {
                        fIdx = fm.get(mapped[at.ordinal]);
                    }
                }
                int vi = BytecodeAligner.frameIndexForAt(vmn, vFrames, vIdx, at.value, at.shift);
                int fi = BytecodeAligner.frameIndexForAt(fmn, fFrames, fIdx, at.value, at.shift);
                if (vi < 0 || vi >= vFrames.length || vFrames[vi] == null
                        || fi < 0 || fi >= fFrames.length || fFrames[fi] == null) continue;

                String lvtStatus = checkLvtConflict(vmn, handlerMn, ann, annType, capturesLocals, vFrames[vi], fFrames[fi]);
                if (lvtStatus != null) {
                    if (lvtStatus.startsWith("BROKEN:")) return lvtStatus;
                    if (deferredShift == null) deferredShift = lvtStatus;
                }
            }
        }
        return deferredShift != null ? deferredShift : "OK";
    }

    private static String checkLvtConflict(
            MethodNode vmn,
            MethodNode handlerMn,
            AnnotationNode ann,
            String annType,
            boolean capturesLocals,
            Frame<BasicValue> vf,
            Frame<BasicValue> ff
    ) {
        Type[] hArgs = Type.getArgumentTypes(handlerMn.desc);
        int firstLocal = AdaptModels.firstNonParamSlot(vmn);
        if (capturesLocals) {
            int ciIdx = -1;
            for (int i = 0; i < hArgs.length; i++) if (hArgs[i].getDescriptor().contains("CallbackInfo")) { ciIdx = i; break; }
            if (ciIdx >= 0) {
                int capCount = 0;
                for (int i = ciIdx + 1; i < hArgs.length; i++) {
                    if (hasLocalParamAnnAt(handlerMn, i)) break;
                    capCount++;
                }
                if (capCount > 0) {
                    List<String> vp = nonTopSlotAndTypePrefix(vf, firstLocal, capCount);
                    List<String> fp = nonTopSlotAndTypePrefix(ff, firstLocal, capCount);
                    if (!vp.equals(fp)) return "BROKEN:LOCAL_CAPTURE_CHANGED";
                }
            }
        }
        if ("@ModifyVariable".equals(annType) && !Boolean.TRUE.equals(AdaptModels.getAnnValue(ann, "argsOnly"))
                && AdaptModels.getAnnValue(ann, "name") == null) {
            String desc = Type.getReturnType(handlerMn.desc).getDescriptor();
            Integer idx = (Integer) AdaptModels.getAnnValue(ann, "index");
            Integer ord = (Integer) AdaptModels.getAnnValue(ann, "ordinal");
            if (idx != null && idx >= 0) {
                if (!Objects.equals(BytecodeAligner.slotType(vf, idx), BytecodeAligner.slotType(ff, idx))) {
                    return "BROKEN:MODIFY_VAR_INDEX_CHANGED";
                }
            } else {
                int vc = BytecodeAligner.matchingSlots(vf, desc, 0).size();
                int fc = BytecodeAligner.matchingSlots(ff, desc, 0).size();
                if (ord != null && ord >= 0 && ord >= fc) return "BROKEN:MODIFY_VAR_ORDINAL_OOB";
                if (vc != fc) return "BROKEN:MODIFY_VAR_COUNT_CHANGED";
            }
        }
        for (int p = 0; p < hArgs.length; p++) {
            AnnotationNode lann = findLocalParamAnnAt(handlerMn, p);
            if (lann == null || Boolean.TRUE.equals(AdaptModels.getAnnValue(lann, "argsOnly"))) continue;
            Integer lIdx = (Integer) AdaptModels.getAnnValue(lann, "index");
            String d = hArgs[p].getDescriptor();
            if (d.contains("mixinextras/sugar/ref/")) {
                if (lIdx != null && lIdx >= 0 && !Objects.equals(BytecodeAligner.slotType(vf, lIdx), BytecodeAligner.slotType(ff, lIdx))) {
                    return "BROKEN:LOCAL_REF_CHANGED";
                }
                continue;
            }
            if (lIdx != null && lIdx >= 0) {
                if (!Objects.equals(BytecodeAligner.slotType(vf, lIdx), BytecodeAligner.slotType(ff, lIdx))) {
                    return "BROKEN:LOCAL_INDEX_CHANGED";
                }
            } else {
                Integer lOrd = (Integer) AdaptModels.getAnnValue(lann, "ordinal");
                List<Integer> vs = BytecodeAligner.matchingSlots(vf, d, 0);
                List<Integer> fs = BytecodeAligner.matchingSlots(ff, d, 0);
                if (lOrd != null && lOrd >= 0) {
                    if (lOrd >= fs.size()) return "BROKEN:LOCAL_ORDINAL_OOB";
                    if (vs.size() != fs.size() && !(vs.get(lOrd).equals(fs.get(lOrd)) && vs.get(lOrd) < firstLocal)) {
                        return "SHIFTED:LOCAL_ORDINAL";
                    }
                } else if (vs.size() != fs.size() && fs.size() != 1) {
                    return "BROKEN:LOCAL_AMBIGUOUS";
                }
            }
        }
        return null;
    }

    private boolean validateAdaptedOnTarget(
            MethodNode handlerMn,
            AnnotationNode ann,
            String annType,
            ClassNode fcn,
            MethodNode fmn,
            AdaptModels.Refmap refmap,
            String mixinInternal,
            boolean defaultRemap
    ) {
        Boolean ar = (Boolean) AdaptModels.getAnnValue(ann, "remap");
        boolean remap = ar != null ? ar : defaultRemap;
        Map<String, AdaptModels.SliceSpec> slices = AdaptModels.parseSlices(ann, refmap, mixinInternal, remap);
        if ("@ModifyConstant".equals(annType)) {
            Object cObj = AdaptModels.getAnnValue(ann, "constant");
            List<AdaptModels.ConstantSpec> csList = new ArrayList<>();
            if (cObj instanceof AnnotationNode can) csList.add(AdaptModels.parseConstant(can));
            else if (cObj instanceof List<?> l) for (Object o : l) if (o instanceof AnnotationNode can) csList.add(AdaptModels.parseConstant(can));
            for (AdaptModels.ConstantSpec cs : csList) {
                int[] fr = AdaptModels.resolveSliceRange(fmn, slices.get(cs.sliceId));
                if (fr == null || fr[0] < 0) return false;
                List<Integer> fm = AdaptModels.findConstantMatches(fmn, cs, fr[0], fr[1]);
                if (fm == null || fm.isEmpty()) return false;
                if (cs.ordinal >= 0 && cs.ordinal >= fm.size()) return false;
            }
            return true;
        }

        List<AdaptModels.AtSpec> ats = AdaptModels.parseAts(ann, refmap, mixinInternal, remap);
        boolean capturesLocals = false;
        if ("@Inject".equals(annType)) {
            Object locObj = AdaptModels.getAnnValue(ann, "locals");
            if (locObj instanceof String[] arr && arr.length == 2 && !"NO_CAPTURE".equals(arr[1])) {
                capturesLocals = true;
            }
        }
        boolean hasLocalAnns = hasAnyLocalParamAnn(handlerMn);
        boolean needLvtCheck = capturesLocals || "@ModifyVariable".equals(annType) || hasLocalAnns;
        Frame<BasicValue>[] fFrames = needLvtCheck ? BytecodeAligner.analyzeFrames(fcn.name, fmn, hierarchyParents) : null;

        for (AdaptModels.AtSpec at : ats) {
            int[] fr = AdaptModels.resolveSliceRange(fmn, slices.get(at.sliceId));
            if (fr == null || fr[0] < 0) return false;
            List<Integer> fm = AdaptModels.findAtMatches(fmn, at, fr[0], fr[1], annType, handlerMn, ann, fFrames);
            if (fm == null || fm.isEmpty()) return false;
            if (at.ordinal >= 0 && at.ordinal >= fm.size()) return false;

            int fRawIdx = (at.ordinal >= 0 && at.ordinal < fm.size()) ? fm.get(at.ordinal) : fm.get(0);
            if ("INVOKE_ASSIGN".equals(at.value) && !hasStoreSoonAfter(fmn, fRawIdx)) {
                return false;
            }

            if (needLvtCheck) {
                if (fFrames == null) return false;
                int fi = BytecodeAligner.frameIndexForAt(fmn, fFrames, fRawIdx, at.value, at.shift);
                if (fi < 0 || fi >= fFrames.length || fFrames[fi] == null) return false;
                if (!validateHandlerLvtAtFrame(fmn, handlerMn, ann, annType, capturesLocals, fFrames[fi])) {
                    return false;
                }
            }
        }
        return true;
    }


    static boolean isBrokenTargetSiteCountChange(String annType, AdaptModels.AtSpec at, int vanillaCount, int forgeCount) {
        if (at == null || at.ordinal >= 0 || vanillaCount == forgeCount || forgeCount <= 0) {
            return false;
        }
        String kind = at.value;
        boolean isTargetMemberSite = "INVOKE".equals(kind) || "INVOKE_ASSIGN".equals(kind)
                || "INVOKE_STRING".equals(kind) || "FIELD".equals(kind) || "NEW".equals(kind);
        if (!isTargetMemberSite) {
            return false;
        }
        if ("@Redirect".equals(annType) || "@WrapOperation".equals(annType)
                || "@WrapWithCondition".equals(annType) || "@ModifyExpressionValue".equals(annType)
                || "@ModifyReceiver".equals(annType) || "@ModifyArg".equals(annType)
                || "@ModifyArgs".equals(annType)) {
            return true;
        }
        return "@Inject".equals(annType) && vanillaCount > forgeCount;
    }

    private boolean isAdaptedModifyVarStoreOverwritten(
            MethodNode vmn,
            MethodNode fmn,
            MethodNode handlerMn,
            AnnotationNode ann,
            String annType,
            AdaptModels.Refmap refmap,
            String mixinInternal,
            boolean defaultRemap
    ) {
        if (!"@ModifyVariable".equals(annType) || vmn == null || fmn == null) {
            return false;
        }
        Boolean ar = (Boolean) AdaptModels.getAnnValue(ann, "remap");
        boolean remap = ar != null ? ar : defaultRemap;
        Map<String, AdaptModels.SliceSpec> slices = AdaptModels.parseSlices(ann, refmap, mixinInternal, remap);
        List<AdaptModels.AtSpec> ats = AdaptModels.parseAts(ann, refmap, mixinInternal, remap);
        Frame<BasicValue>[] vFrames = null, fFrames = null;
        for (AdaptModels.AtSpec at : ats) {
            if (!"STORE".equals(at.value)) continue;
            int[] vr = AdaptModels.resolveSliceRange(vmn, slices.get(at.sliceId));
            int[] fr = AdaptModels.resolveSliceRange(fmn, slices.get(at.sliceId));
            if (vr == null || fr == null || vr[0] < 0 || fr[0] < 0) continue;
            if (vFrames == null) vFrames = BytecodeAligner.analyzeFrames("java/lang/Object", vmn, hierarchyParents);
            if (fFrames == null) fFrames = BytecodeAligner.analyzeFrames("java/lang/Object", fmn, hierarchyParents);
            List<Integer> vm = AdaptModels.findAtMatches(vmn, at, vr[0], vr[1], annType, handlerMn, ann, vFrames);
            List<Integer> fm = AdaptModels.findAtMatches(fmn, at, fr[0], fr[1], annType, handlerMn, ann, fFrames);
            if (isModifyVarStoreOverwrittenInForge(vmn, fmn, annType, at, vm, fm)) {
                return true;
            }
        }
        return false;
    }

    static boolean isModifyVarStoreOverwrittenInForge(
            MethodNode vmn,
            MethodNode fmn,
            String annType,
            AdaptModels.AtSpec at,
            List<Integer> vm,
            List<Integer> fm
    ) {
        if (!"@ModifyVariable".equals(annType) || at == null || !"STORE".equals(at.value)) {
            return false;
        }
        if ("BEFORE".equals(at.shift) || vm == null || fm == null || vm.isEmpty() || fm.isEmpty()) {
            return false;
        }
        if (at.ordinal >= 0) {
            if (at.ordinal >= vm.size() || at.ordinal >= fm.size()) {
                return false;
            }
            boolean vLive = isStoreReadBeforeOverwrite(vmn, vm.get(at.ordinal));
            boolean fLive = isStoreReadBeforeOverwrite(fmn, fm.get(at.ordinal));
            return vLive && !fLive;
        }
        int vLiveCount = 0;
        for (int idx : vm) {
            if (isStoreReadBeforeOverwrite(vmn, idx)) vLiveCount++;
        }
        int fLiveCount = 0;
        for (int idx : fm) {
            if (isStoreReadBeforeOverwrite(fmn, idx)) fLiveCount++;
        }
        return vLiveCount > 0 && fLiveCount < vLiveCount;
    }

    static boolean isStoreReadBeforeOverwrite(MethodNode mn, int storeInsnIdx) {
        if (mn == null || mn.instructions == null || storeInsnIdx < 0 || storeInsnIdx >= mn.instructions.size()) {
            return false;
        }
        AbstractInsnNode storeNode = mn.instructions.get(storeInsnIdx);
        int storeOp = storeNode.getOpcode();
        if (!(storeNode instanceof VarInsnNode storeVin) || storeOp < Opcodes.ISTORE || storeOp > Opcodes.ASTORE) {
            return false;
        }
        int slot = storeVin.var;
        int n = mn.instructions.size();
        if (storeInsnIdx + 1 >= n) {
            return false;
        }

        Map<LabelNode, Integer> labelIdx = new IdentityHashMap<>();
        for (int i = 0; i < n; i++) {
            if (mn.instructions.get(i) instanceof LabelNode ln) {
                labelIdx.put(ln, i);
            }
        }

        boolean[] visited = new boolean[n];
        Deque<Integer> q = new ArrayDeque<>();
        visited[storeInsnIdx + 1] = true;
        q.add(storeInsnIdx + 1);

        while (!q.isEmpty()) {
            int idx = q.poll();
            AbstractInsnNode insn = mn.instructions.get(idx);
            int op = insn.getOpcode();

            if (insn instanceof VarInsnNode vin && vin.var == slot) {
                if (op >= Opcodes.ILOAD && op <= Opcodes.ALOAD) {
                    return true;
                }
                if (op >= Opcodes.ISTORE && op <= Opcodes.ASTORE) {
                    continue;
                }
            } else if (insn instanceof IincInsnNode iinc && iinc.var == slot) {
                return true;
            }

            if (op >= 0 && mn.tryCatchBlocks != null) {
                for (TryCatchBlockNode tcb : mn.tryCatchBlocks) {
                    Integer s = labelIdx.get(tcb.start);
                    Integer e = labelIdx.get(tcb.end);
                    Integer h = labelIdx.get(tcb.handler);
                    if (s != null && e != null && h != null && idx >= s && idx < e && !visited[h]) {
                        visited[h] = true;
                        q.add(h);
                    }
                }
            }

            if (insn instanceof JumpInsnNode jmp) {
                Integer t = labelIdx.get(jmp.label);
                if (t != null && !visited[t]) {
                    visited[t] = true;
                    q.add(t);
                }
                if (op != Opcodes.GOTO && idx + 1 < n && !visited[idx + 1]) {
                    visited[idx + 1] = true;
                    q.add(idx + 1);
                }
            } else if (insn instanceof TableSwitchInsnNode ts) {
                Integer d = labelIdx.get(ts.dflt);
                if (d != null && !visited[d]) { visited[d] = true; q.add(d); }
                if (ts.labels != null) {
                    for (LabelNode ln : ts.labels) {
                        Integer t = labelIdx.get(ln);
                        if (t != null && !visited[t]) { visited[t] = true; q.add(t); }
                    }
                }
            } else if (insn instanceof LookupSwitchInsnNode ls) {
                Integer d = labelIdx.get(ls.dflt);
                if (d != null && !visited[d]) { visited[d] = true; q.add(d); }
                if (ls.labels != null) {
                    for (LabelNode ln : ls.labels) {
                        Integer t = labelIdx.get(ln);
                        if (t != null && !visited[t]) { visited[t] = true; q.add(t); }
                    }
                }
            } else if ((op >= Opcodes.IRETURN && op <= Opcodes.RETURN) || op == Opcodes.ATHROW) {
                // Terminal
            } else if (idx + 1 < n && !visited[idx + 1]) {
                visited[idx + 1] = true;
                q.add(idx + 1);
            }
        }
        return false;
    }

    private static boolean hasStoreSoonAfter(MethodNode mn, int rawIdx) {
        int realSteps = 0;
        for (int i = rawIdx + 1; i < mn.instructions.size() && realSteps < 16; i++) {
            int op = mn.instructions.get(i).getOpcode();
            if (op < 0) continue;
            realSteps++;
            if (op >= Opcodes.ISTORE && op <= Opcodes.ASTORE) return true;
            if (op == Opcodes.RETURN || (op >= Opcodes.IRETURN && op <= Opcodes.ARETURN) || op == Opcodes.ATHROW) {
                return false;
            }
        }
        return false;
    }

    private boolean validateHandlerLvtAtFrame(
            MethodNode fmn,
            MethodNode handlerMn,
            AnnotationNode ann,
            String annType,
            boolean capturesLocals,
            Frame<BasicValue> ff
    ) {
        Type[] hArgs = Type.getArgumentTypes(handlerMn.desc);
        int firstLocal = AdaptModels.firstNonParamSlot(fmn);
        if (capturesLocals) {
            int ciIdx = -1;
            for (int i = 0; i < hArgs.length; i++) {
                if (hArgs[i].getDescriptor().contains("CallbackInfo")) { ciIdx = i; break; }
            }
            if (ciIdx >= 0) {
                List<String> expectedTypes = new ArrayList<>();
                for (int i = ciIdx + 1; i < hArgs.length; i++) {
                    if (hasLocalParamAnnAt(handlerMn, i)) break;
                    expectedTypes.add(hArgs[i].getDescriptor());
                }
                if (!expectedTypes.isEmpty()) {
                    // Check both live types AND that no Forge-inserted intermediate slot shifted indices
                    // (e.g. a sibling branch holding a local in an earlier slot that Sponge Mixin's
                    // LVT still accounts for).
                    List<Integer> fLiveSlots = liveSlotIndices(ff, firstLocal);
                    if (fLiveSlots.size() < expectedTypes.size()) return false;
                    int expectedNextSlot = firstLocal;
                    for (int i = 0; i < expectedTypes.size(); i++) {
                        int s = fLiveSlots.get(i);
                        if (s != expectedNextSlot) return false;
                        String foundDesc = BytecodeAligner.slotType(ff, s);
                        if (!isLvtDescCompatible(foundDesc, expectedTypes.get(i))) {
                            return false;
                        }
                        Type et = Type.getType(expectedTypes.get(i));
                        expectedNextSlot += et.getSize();
                    }
                }
            }
        }
        if ("@ModifyVariable".equals(annType) && !Boolean.TRUE.equals(AdaptModels.getAnnValue(ann, "argsOnly"))
                && AdaptModels.getAnnValue(ann, "name") == null) {
            String desc = Type.getReturnType(handlerMn.desc).getDescriptor();
            Integer idx = (Integer) AdaptModels.getAnnValue(ann, "index");
            Integer ord = (Integer) AdaptModels.getAnnValue(ann, "ordinal");
            if (idx != null && idx >= 0) {
                if (!isLvtDescCompatible(BytecodeAligner.slotType(ff, idx), desc)) {
                    return false;
                }
            } else {
                List<Integer> fs = BytecodeAligner.matchingSlots(ff, desc, 0);
                if (fs.isEmpty()) return false;
                if (ord != null && ord >= 0) {
                    if (ord >= fs.size()) return false;
                } else if (fs.size() != 1) {
                    // Implicit @ModifyVariable (no index/ordinal/name) fails in Sponge Mixin if >1 candidate exists!
                    return false;
                }
            }
        }
        for (int p = 0; p < hArgs.length; p++) {
            AnnotationNode lann = findLocalParamAnnAt(handlerMn, p);
            if (lann == null || Boolean.TRUE.equals(AdaptModels.getAnnValue(lann, "argsOnly"))
                    || AdaptModels.getAnnValue(lann, "name") != null) continue;
            String d = hArgs[p].getDescriptor();
            if (d.contains("mixinextras/sugar/ref/")) continue;
            Integer lIdx = (Integer) AdaptModels.getAnnValue(lann, "index");
            if (lIdx != null && lIdx >= 0) {
                if (!isLvtDescCompatible(BytecodeAligner.slotType(ff, lIdx), d)) {
                    return false;
                }
            } else {
                Integer lOrd = (Integer) AdaptModels.getAnnValue(lann, "ordinal");
                List<Integer> fs = BytecodeAligner.matchingSlots(ff, d, 0);
                if (lOrd != null && lOrd >= 0 && lOrd >= fs.size()) return false;
                if ((lOrd == null || lOrd < 0) && fs.size() != 1) return false;
            }
        }
        return true;
    }

    private boolean isLvtDescCompatible(String actualDesc, String expectedDesc) {
        if (BytecodeAligner.localTypeMatches(actualDesc, expectedDesc)) return true;
        if ("REF".equals(actualDesc) && (expectedDesc.startsWith("L") || expectedDesc.startsWith("["))) return true;
        if (actualDesc == null || expectedDesc == null) return false;
        if (expectedDesc.equals("Ljava/lang/Object;") && (actualDesc.startsWith("L") || actualDesc.startsWith("["))) return true;
        if (actualDesc.startsWith("L") && actualDesc.endsWith(";")
                && expectedDesc.startsWith("L") && expectedDesc.endsWith(";")) {
            String sub = actualDesc.substring(1, actualDesc.length() - 1);
            String sup = expectedDesc.substring(1, expectedDesc.length() - 1);
            Deque<String> q = new ArrayDeque<>();
            Set<String> seen = new HashSet<>();
            q.add(sub);
            while (!q.isEmpty()) {
                String cur = q.poll();
                if (!seen.add(cur)) continue;
                if (cur.equals(sup)) return true;
                List<String> ps = hierarchyParents.get(cur);
                if (ps != null) q.addAll(ps);
            }
        }
        return false;
    }

    private static void injectTraceSafe(MethodNode mn, String traceId) {
        if (mn == null || mn.instructions == null) return;
        // Check if any branch/switch/try-catch targets a leading LabelNode before the first real instruction
        LabelNode leadingTargeted = null;
        for (AbstractInsnNode n = mn.instructions.getFirst(); n != null; n = n.getNext()) {
            if (n.getOpcode() >= 0) break;
            if (n instanceof LabelNode ln && isLabelReferenced(mn, ln)) {
                leadingTargeted = ln;
                break;
            }
        }
        BridgeEmitter.injectExecutionTraceHook(mn, traceId);
        if (leadingTargeted != null) {
            // Ensure a valid FrameNode exists on the jump-targeted original entry label
            boolean hasFrameRightAfter = false;
            for (AbstractInsnNode n = leadingTargeted.getNext(); n != null && n.getOpcode() < 0; n = n.getNext()) {
                if (n instanceof FrameNode) { hasFrameRightAfter = true; break; }
            }
            if (!hasFrameRightAfter) {
                mn.instructions.insert(leadingTargeted, new FrameNode(Opcodes.F_SAME, 0, null, 0, null));
            }
        }
    }

    private static boolean isLabelReferenced(MethodNode mn, LabelNode target) {
        if (mn.tryCatchBlocks != null) {
            for (TryCatchBlockNode tcb : mn.tryCatchBlocks) {
                if (tcb.start == target || tcb.end == target || tcb.handler == target) return true;
            }
        }
        for (AbstractInsnNode n = mn.instructions.getFirst(); n != null; n = n.getNext()) {
            if (n instanceof JumpInsnNode j && j.label == target) return true;
            if (n instanceof TableSwitchInsnNode ts) {
                if (ts.dflt == target) return true;
                if (ts.labels != null && ts.labels.contains(target)) return true;
            }
            if (n instanceof LookupSwitchInsnNode ls) {
                if (ls.dflt == target) return true;
                if (ls.labels != null && ls.labels.contains(target)) return true;
            }
        }
        return false;
    }

    // ---- Helper methods ----

    private ClassNode getVanillaClassNode(String targetInter) {
        if (targetInter == null) return null;
        return vanillaNodes.computeIfAbsent(targetInter, k -> {
            byte[] b = vanillaBytesByInter.get(k);
            if (b == null) return null;
            ClassNode cn = new ClassNode();
            new ClassReader(b).accept(cn, 0);
            if (cn.methods != null) {
                for (MethodNode mn : cn.methods) {
                    if (mn.instructions != null) {
                        mn.instructions.toArray();
                    }
                }
            }
            return cn;
        });
    }

    private ClassNode getCurrentForgeClassNode(String targetInter) {
        if (targetInter == null) return null;
        // Always read fresh if fallback modified the class; cache otherwise
        String dot = targetInter.replace('/', '.');
        byte[] b = patchedClassesByDot.get(dot);
        if (b == null) return null;
        ClassNode cn = new ClassNode();
        new ClassReader(b).accept(cn, 0);
        forgeNodes.put(targetInter, cn);
        return cn;
    }

    private static List<String> extractTargetClasses(AnnotationNode mixinAnn, AdaptModels.Refmap refmap, String mixinInternal, boolean defaultRemap) {
        List<String> out = new ArrayList<>();
        Object valObj = AdaptModels.getAnnValue(mixinAnn, "value");
        if (valObj instanceof List<?> list) {
            for (Object o : list) if (o instanceof Type t) out.add(t.getInternalName());
        }
        Object tgtObj = AdaptModels.getAnnValue(mixinAnn, "targets");
        if (tgtObj instanceof List<?> list) {
            for (Object o : list) {
                String raw = String.valueOf(o).replace('.', '/');
                String mapped = defaultRemap ? refmap.remap(mixinInternal, raw) : raw;
                if (mapped.startsWith("L") && mapped.endsWith(";")) mapped = mapped.substring(1, mapped.length() - 1);
                out.add(mapped.replace('.', '/'));
            }
        }
        return out;
    }

    private static List<String> extractRawTargetMethods(
            AnnotationNode an, String annType, MethodNode mn, AdaptModels.Refmap refmap, String mixinInternal, boolean remap
    ) {
        List<String> out = new ArrayList<>();
        if ("@Overwrite".equals(annType)) {
            String mapped = remap ? refmap.remap(mixinInternal, mn.name + mn.desc) : (mn.name + mn.desc);
            if (mapped.equals(mn.name + mn.desc) && remap) {
                String only = refmap.remap(mixinInternal, mn.name);
                if (!only.equals(mn.name)) mapped = only;
            }
            out.add(mapped);
            return out;
        }
        Object mObj = AdaptModels.getAnnValue(an, "method");
        if (mObj instanceof List<?> list) {
            for (Object o : list) {
                String raw = String.valueOf(o);
                out.add(remap ? refmap.remap(mixinInternal, raw) : raw);
            }
        } else if (mObj instanceof String s) {
            out.add(remap ? refmap.remap(mixinInternal, s) : s);
        }
        return out;
    }

    private static int firstVanillaMatchIdx(MethodNode vmn, AnnotationNode ann, String annType, MethodNode handlerMn, AdaptModels.Refmap refmap, String mixinInternal, boolean remap) {
        List<AdaptModels.AtSpec> ats = AdaptModels.parseAts(ann, refmap, mixinInternal, remap);
        if (ats.isEmpty()) return -1;
        AdaptModels.AtSpec at = ats.get(0);
        Map<String, AdaptModels.SliceSpec> slices = AdaptModels.parseSlices(ann, refmap, mixinInternal, remap);
        int[] vr = AdaptModels.resolveSliceRange(vmn, slices.get(at.sliceId));
        if (vr == null || vr[0] < 0) return -1;
        List<Integer> vm = AdaptModels.findAtMatches(vmn, at, vr[0], vr[1], annType, handlerMn);
        if (vm == null || vm.isEmpty()) return -1;
        return (at.ordinal >= 0 && at.ordinal < vm.size()) ? vm.get(at.ordinal) : vm.get(0);
    }

    private static int firstForgeMatchIdx(MethodNode fmn, AnnotationNode ann, String annType, MethodNode handlerMn, AdaptModels.Refmap refmap, String mixinInternal, boolean remap) {
        List<AdaptModels.AtSpec> ats = AdaptModels.parseAts(ann, refmap, mixinInternal, remap);
        if (ats.isEmpty()) return -1;
        AdaptModels.AtSpec at = ats.get(0);
        Map<String, AdaptModels.SliceSpec> slices = AdaptModels.parseSlices(ann, refmap, mixinInternal, remap);
        int[] fr = AdaptModels.resolveSliceRange(fmn, slices.get(at.sliceId));
        if (fr == null || fr[0] < 0) return -1;
        List<Integer> fm = AdaptModels.findAtMatches(fmn, at, fr[0], fr[1], annType, handlerMn);
        if (fm == null || fm.isEmpty()) return -1;
        return (at.ordinal >= 0 && at.ordinal < fm.size()) ? fm.get(at.ordinal) : fm.get(0);
    }

    private static String firstAtValue(AnnotationNode ann, AdaptModels.Refmap refmap, String mixinInternal, boolean remap) {
        List<AdaptModels.AtSpec> ats = AdaptModels.parseAts(ann, refmap, mixinInternal, remap);
        return ats.isEmpty() ? "" : (ats.get(0).value != null ? ats.get(0).value : "");
    }

    private static String firstAtShift(AnnotationNode ann, AdaptModels.Refmap refmap, String mixinInternal, boolean remap) {
        List<AdaptModels.AtSpec> ats = AdaptModels.parseAts(ann, refmap, mixinInternal, remap);
        return ats.isEmpty() ? "NONE" : ats.get(0).shift;
    }

    private static List<String> nonTopSlotAndTypePrefix(Frame<BasicValue> f, int firstLocal, int limit) {
        List<String> out = new ArrayList<>();
        for (int s = firstLocal; s < f.getLocals() && out.size() < limit; s++) {
            BasicValue v = f.getLocal(s);
            if (v == null || v == BasicValue.UNINITIALIZED_VALUE) continue;
            out.add(s + ":" + (v.getType() != null ? v.getType().getDescriptor() : "REF"));
            if (v.getSize() == 2) s++;
        }
        return out;
    }

    private static List<Integer> liveSlotIndices(Frame<BasicValue> f, int firstLocal) {
        List<Integer> out = new ArrayList<>();
        for (int s = firstLocal; s < f.getLocals(); s++) {
            BasicValue v = f.getLocal(s);
            if (v == null || v == BasicValue.UNINITIALIZED_VALUE) continue;
            out.add(s);
            if (v.getSize() == 2) s++;
        }
        return out;
    }

    private static boolean hasAnyLocalParamAnn(MethodNode mn) {
        Type[] args = Type.getArgumentTypes(mn.desc);
        for (int i = 0; i < args.length; i++) if (hasLocalParamAnnAt(mn, i)) return true;
        return false;
    }

    private static boolean hasLocalParamAnnAt(MethodNode mn, int idx) {
        return findLocalParamAnnAt(mn, idx) != null;
    }

    private static AnnotationNode findLocalParamAnnAt(MethodNode mn, int idx) {
        if (mn.visibleParameterAnnotations != null && idx < mn.visibleParameterAnnotations.length && mn.visibleParameterAnnotations[idx] != null) {
            for (AnnotationNode an : mn.visibleParameterAnnotations[idx]) if (AdaptModels.ME_LOCAL_DESC.equals(an.desc)) return an;
        }
        if (mn.invisibleParameterAnnotations != null && idx < mn.invisibleParameterAnnotations.length && mn.invisibleParameterAnnotations[idx] != null) {
            for (AnnotationNode an : mn.invisibleParameterAnnotations[idx]) if (AdaptModels.ME_LOCAL_DESC.equals(an.desc)) return an;
        }
        return null;
    }

    private static boolean isInternalOrForgeConfig(String cfgName, IMixinConfig cfg) {
        if (cfgName.startsWith("artynis_rotcennoc")
                || cfgName.startsWith("artynis-rotcennoc")
                || cfgName.startsWith("artynis_compat_")) {
            return true;
        }
        if (ArtynisMixinErrorHandler.isForgeMixinConfig(cfgName)) return true;
        String modId = resolveFabricModId(cfg);
        return "artynis_rotcennoc".equals(modId)
                || "artynis_rotcennoc_patches".equals(modId)
                || (modId != null && modId.startsWith("artynis-compat:"));
    }

    private static String resolveFabricModId(IMixinConfig cfg) {
        for (String key : new String[]{"fabric-modId", "fabric-mod-id", "modId"}) {
            try {
                Object d = cfg.getDecoration(key);
                if (d != null) return String.valueOf(d);
            } catch (Throwable t) {
                LOGGER.debug("Failed to read decoration {} on {}: {}", key, cfg.getName(), t.toString());
            }
        }
        return cfg.getName();
    }

    private static void collectConfigSection(JsonObject cfgObj, String key, List<String> out) {
        if (cfgObj.has(key) && cfgObj.get(key).isJsonArray()) {
            for (JsonElement el : cfgObj.getAsJsonArray(key)) {
                if (el.isJsonPrimitive()) out.add(el.getAsString());
            }
        }
    }

    private static JsonObject readJsonResource(ClassLoader cl, String path) {
        String txt = readTextResource(cl, path);
        if (txt == null) return null;
        try {
            return JsonParser.parseString(txt).getAsJsonObject();
        } catch (Throwable t) {
            return null;
        }
    }

    private static String readColocatedOrClasspathText(java.net.URL anchorUrl, ClassLoader cl, String relPath) {
        if (relPath == null || relPath.isEmpty()) return null;
        String norm = relPath.startsWith("/") ? relPath.substring(1) : relPath;
        if (anchorUrl != null) {
            try {
                String spec = anchorUrl.toString();
                int bang = spec.indexOf("!/");
                if (spec.startsWith("jar:") && bang > 0) {
                    java.net.URL sib = new java.net.URL(spec.substring(0, bang + 2) + norm);
                    java.net.URLConnection connection = sib.openConnection();
                    connection.setUseCaches(false);
                    try (InputStream is = connection.getInputStream()) {
                        return new String(is.readAllBytes(), StandardCharsets.UTF_8);
                    }
                }
            } catch (Throwable t) {
                LOGGER.debug("Colocated resource probe fallback: {}", t.toString());
            }
        }
        return readTextResource(cl, norm);
    }

    private static String readTextResource(ClassLoader cl, String path) {
        if (cl == null || path == null) return null;
        try (InputStream is = cl.getResourceAsStream(path)) {
            if (is == null) return null;
            return new String(is.readAllBytes(), StandardCharsets.UTF_8);
        } catch (Throwable t) {
            return null;
        }
    }

    private static byte[] readClassBytes(ClassLoader cl, String internalName) {
        if (cl == null || internalName == null) return null;
        try (InputStream is = cl.getResourceAsStream(internalName + ".class")) {
            return is != null ? is.readAllBytes() : null;
        } catch (Throwable t) {
            return null;
        }
    }

    private static ClassNode cloneClassNode(ClassNode src) {
        ClassWriter cw = new ClassWriter(0);
        src.accept(cw);
        ClassNode copy = new ClassNode();
        new ClassReader(cw.toByteArray()).accept(copy, 0);
        return copy;
    }

    private static MethodNode findSameMethod(ClassNode cn, MethodNode orig) {
        for (MethodNode mn : cn.methods) if (mn.name.equals(orig.name) && mn.desc.equals(orig.desc)) return mn;
        return null;
    }

    private static MethodNode findMethodByNameDesc(ClassNode cn, String name, String desc, MethodNode fallback) {
        MethodNode m = AdaptModels.findMethod(cn, name, desc);
        return m != null ? m : fallback;
    }

    private static AnnotationNode findMatchingAnnotation(MethodNode mn, AnnotationNode orig) {
        if (mn == null) return null;
        for (AnnotationNode an : AdaptModels.allAnnotations(mn)) {
            if (orig.desc.equals(an.desc)) return an;
        }
        return null;
    }

    private static AnnotationNode findInjectorAnnOnMethod(MethodNode mn, AnnotationNode fallback) {
        for (AnnotationNode an : AdaptModels.allAnnotations(mn)) {
            if (AdaptModels.MIXIN_ANNS.containsKey(an.desc)) return an;
        }
        return fallback;
    }

    private static void appendDetail(StringBuilder sb, String s) {
        if (s == null || s.isEmpty()) return;
        if (!sb.isEmpty()) sb.append(" | ");
        sb.append(s);
    }
}
