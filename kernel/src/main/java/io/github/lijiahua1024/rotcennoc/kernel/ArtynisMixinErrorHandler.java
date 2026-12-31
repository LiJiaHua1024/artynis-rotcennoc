package io.github.lijiahua1024.rotcennoc.kernel;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.lijiahua1024.rotcennoc.kernel.adapt.MixinAutoAdapter;
import io.github.lijiahua1024.rotcennoc.kernel.adapt.VanillaFallbackManager;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.asm.mixin.MixinEnvironment;
import org.spongepowered.asm.mixin.Mixins;
import org.spongepowered.asm.mixin.extensibility.IMixinConfig;
import org.spongepowered.asm.mixin.extensibility.IMixinErrorHandler;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;
import org.spongepowered.asm.mixin.transformer.Config;
import org.spongepowered.asm.mixin.transformer.IMixinTransformer;

import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.LinkedHashSet;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reports exact failing mod, mixin class, target class, target method, and failure category
 * (CONFLICT_METHOD vs OTHER) whenever any Mixin fails to prepare or apply (D8, Task 07 Req 3).
 * Covers both InvalidMixinException (via IMixinErrorHandler) and InjectionError / MixinError
 * (via a transparent IMixinTransformer delegating wrapper on KnotClassDelegate, since Sponge
 * Mixin's MixinProcessor does not pass InjectionError to IMixinErrorHandler).
 * Never suppresses errors during normal runs.
 */
public final class ArtynisMixinErrorHandler implements IMixinErrorHandler {
    private static final Logger LOGGER = LoggerFactory.getLogger("artynis-mixin-error");

    public static final String CATEGORY_CONFLICT_METHOD = "CONFLICT_METHOD";
    public static final String CATEGORY_OTHER = "OTHER";

    private static final Pattern CLASS_COLON_METHOD_RE =
            Pattern.compile("([a-zA-Z0-9_/$\\.]+)::([a-zA-Z0-9_$<>]+)(\\([^)]*\\)\\[*(?:L[^\\s\\],;'\"]+;|[ZBCSIJFDV]))?");
    private static final Pattern TARGET_METHOD_QUOTE_RE =
            Pattern.compile("(?:target method|target|@Shadow method|@Overwrite method|@Invoker|@Accessor)\\s+'?([a-zA-Z0-9_$<>]+(?:\\([^)]*\\)[^\\s\\],;'\"]*)?)'?");
    private static final Pattern TARGET_CLASS_NOT_FOUND_RE =
            Pattern.compile("Target class '([^']+)'");
    private static final Pattern IN_CONFIG_MIXIN_RE =
            Pattern.compile("(?:\\bin\\s+|callback\\s+|Mixin\\s+\\[|->\\s*)([^\\s:\\]\\[]+\\.json):([A-Za-z0-9_$.]+)(?:\\s+from\\s+mod\\s+\\[?([A-Za-z0-9_.-]+?)\\]?(?=->|\\s|\\]|$))?");
    private static final Pattern CALLBACK_METHOD_RE =
            Pattern.compile("(?:Callback method|Argument modifier method|Arguments modifier method|Variable modifier method|Constant modifier method|Redirector|Redirect method|handler method|Modify\\w+ method)\\s+([A-Za-z0-9_$<>]+)(\\([^)]*\\)[^\\s]+)|(?:->@[A-Za-z0-9_]+(?:\\[[^\\]]*\\])?::|injection failed in\\s+[a-zA-Z0-9_/$\\.]+::)([A-Za-z0-9_$<>]+)(\\([^)]*\\)[^\\s\\],;'\"]*)?");

    private static final Set<String> INJECTOR_ANNOTATION_DESCS = Set.of(
            "Lorg/spongepowered/asm/mixin/injection/Inject;",
            "Lorg/spongepowered/asm/mixin/injection/Redirect;",
            "Lorg/spongepowered/asm/mixin/injection/ModifyArg;",
            "Lorg/spongepowered/asm/mixin/injection/ModifyArgs;",
            "Lorg/spongepowered/asm/mixin/injection/ModifyVariable;",
            "Lorg/spongepowered/asm/mixin/injection/ModifyConstant;",
            "Lcom/llamalad7/mixinextras/injector/ModifyExpressionValue;",
            "Lcom/llamalad7/mixinextras/injector/ModifyReturnValue;",
            "Lcom/llamalad7/mixinextras/injector/ModifyReceiver;",
            "Lcom/llamalad7/mixinextras/injector/WrapWithCondition;",
            "Lcom/llamalad7/mixinextras/injector/wrapoperation/WrapOperation;",
            "Lcom/llamalad7/mixinextras/injector/wrapmethod/WrapMethod;"
    );

    public record FailureClassification(String category, String matchedConflict, String targetMethodHint) {}

    public record MixinFailureRecord(
            String phase,
            String category,
            String matchedConflict,
            String modId,
            String mixinConfig,
            String mixinClass,
            String targetClass,
            String targetMethodHint,
            String exceptionClass,
            String message
    ) {}

    private record PendingApplyFailure(IMixinConfig config, Throwable th, IMixinInfo mixin, String targetClassName) {}

    private static final List<MixinFailureRecord> RECORDED = new CopyOnWriteArrayList<>();
    private static final Set<Throwable> REPORTED_THROWABLES = Collections.synchronizedSet(
            Collections.newSetFromMap(new IdentityHashMap<>())
    );
    private static final ThreadLocal<List<PendingApplyFailure>> REACTIVE_ATTEMPT_FAILURES = new ThreadLocal<>();
    private static volatile Set<String> activeConflictMethods = Collections.emptySet();
    private static final Map<String, String> CONFIG_TO_MOD_ID = new ConcurrentHashMap<>();
    private static final Set<String> FORGE_MOD_IDS = ConcurrentHashMap.newKeySet();
    private static volatile boolean transformerWrapped = false;
    private static final ThreadLocal<Boolean> ADAPTING_UNVISITED = ThreadLocal.withInitial(() -> Boolean.FALSE);
    private static final Map<Object, Boolean> WRAPPED_DELEGATES = Collections.synchronizedMap(new WeakHashMap<>());
    private static final Map<Object, IMixinTransformer> PROXY_TO_ORIGINAL =
            Collections.synchronizedMap(new WeakHashMap<>());

    /**
     * Returns the shared monitor guarding Sponge Mixin's unsynchronized {@code MixinProcessor},
     * {@code ClassInfo.cache}, and {@code Locals.calculatedLocalVariables} static maps: the unwrapped
     * active {@link IMixinTransformer} instance when present, or {@code ClassInfo.class} otherwise.
     */
    public static Object resolveMixinMonitor() {
        try {
            Object active = org.spongepowered.asm.mixin.MixinEnvironment
                    .getCurrentEnvironment()
                    .getActiveTransformer();
            if (active != null) {
                IMixinTransformer unwrapped = PROXY_TO_ORIGINAL.get(active);
                return unwrapped != null ? unwrapped : active;
            }
        } catch (Throwable t) {
            LOGGER.debug("MixinEnvironment active transformer unavailable while resolving Mixin monitor: {}",
                    t.toString());
        }
        return org.spongepowered.asm.mixin.transformer.ClassInfo.class;
    }

    public static void setActiveConflictMethods(Set<String> conflicts) {
        activeConflictMethods = conflicts != null ? Set.copyOf(conflicts) : Collections.emptySet();
    }

    public static void registerForgeMixinConfig(String configName, String modId) {
        if (configName != null && modId != null) {
            CONFIG_TO_MOD_ID.put(configName, modId);
            FORGE_MOD_IDS.add(modId);
        }
    }

    public static void registerForgeModId(String modId) {
        if (modId != null && !modId.isEmpty()) {
            FORGE_MOD_IDS.add(modId);
        }
    }

    public static boolean isForgeMixinConfig(String configName) {
        return configName != null && CONFIG_TO_MOD_ID.containsKey(configName);
    }

    public static boolean isForgeModId(String modId) {
        return modId != null && !modId.isEmpty()
                && (FORGE_MOD_IDS.contains(modId) || CONFIG_TO_MOD_ID.containsValue(modId));
    }

    public static Set<String> registeredForgeMixinConfigs() {
        return Collections.unmodifiableSet(CONFIG_TO_MOD_ID.keySet());
    }

    public static void clearForgeRegistrationsForTest() {
        CONFIG_TO_MOD_ID.clear();
        FORGE_MOD_IDS.clear();
    }

    public static List<MixinFailureRecord> recordedFailures() {
        return List.copyOf(RECORDED);
    }

    public static void clearRecorded() {
        RECORDED.clear();
        REPORTED_THROWABLES.clear();
    }

    /**
     * Wraps KnotClassDelegate.mixinTransformer with a transparent IMixinTransformer proxy so
     * Mixin failures that bypass IMixinErrorHandler (specifically InjectionError thrown from
     * InjectionInfo.postInject) are logged with exact mod, mixin, target, and CONFLICT_METHOD vs
     * OTHER classification before rethrowing the original error untouched.
     */
    public static synchronized void installTransformerWrapper(ClassLoader knotClassLoader) {
        if (knotClassLoader == null) return;
        try {
            Field delegateField = findField(knotClassLoader.getClass(), "delegate");
            if (delegateField == null) {
                LOGGER.warn("Could not find KnotClassLoader.delegate field; skipping IMixinTransformer diagnostic wrapper");
                return;
            }
            delegateField.setAccessible(true);
            Object delegate = delegateField.get(knotClassLoader);
            if (delegate == null) return;

            Field mtField = findField(delegate.getClass(), "mixinTransformer");
            if (mtField == null) {
                LOGGER.warn("Could not find KnotClassDelegate.mixinTransformer field");
                return;
            }
            mtField.setAccessible(true);
            IMixinTransformer original = (IMixinTransformer) mtField.get(delegate);
            if (original == null) {
                return;
            }
            // Not a map lookup: that would call hashCode() on a transformer that may itself be a proxy.
            if ((Proxy.isProxyClass(original.getClass())
                    && Proxy.getInvocationHandler(original) instanceof ArtynisTransformerHandler)
                    || WRAPPED_DELEGATES.containsKey(delegate)) {
                transformerWrapped = true;
                return;
            }

            IMixinTransformer wrapped = (IMixinTransformer) Proxy.newProxyInstance(
                    IMixinTransformer.class.getClassLoader(),
                    new Class<?>[]{IMixinTransformer.class},
                    new ArtynisTransformerHandler(original, knotClassLoader)
            );
            PROXY_TO_ORIGINAL.put(wrapped, original);
            mtField.set(delegate, wrapped);
            WRAPPED_DELEGATES.put(delegate, Boolean.TRUE);
            transformerWrapped = true;
            LOGGER.debug("Installed diagnostic IMixinTransformer wrapper on KnotClassDelegate");
        } catch (Throwable t) {
            LOGGER.warn("Failed to install IMixinTransformer diagnostic wrapper: {}", t.toString());
        }
    }

    private static Set<String> adaptUnvisitedFabricMixinsBeforeSelect(IMixinTransformer original) {
        if (Boolean.TRUE.equals(ADAPTING_UNVISITED.get()) || Mixins.getUnvisitedCount() <= 0) {
            return Collections.emptySet();
        }
        Object processor = null;
        try {
            Field procField = findField(original.getClass(), "processor");
            if (procField != null) {
                procField.setAccessible(true);
                processor = procField.get(original);
            }
            if (processor != null && isProcessorReEntranceLocked(processor)) {
                return Collections.emptySet();
            }
        } catch (Throwable t) {
            LOGGER.debug("Could not inspect MixinTransformer.processor before select: {}", t.toString());
        }

        ADAPTING_UNVISITED.set(Boolean.TRUE);
        try {
            Set<String> reverted = new LinkedHashSet<>(ArtynisPatchInstaller.adaptLateFabricMixinsAndGetReverted());
            if (processor != null && Mixins.getUnvisitedCount() > 0) {
                Method checkSelect = findCheckSelectMethod(processor.getClass());
                Field transformedCountField = findField(processor.getClass(), "transformedCount");
                if (transformedCountField != null) {
                    transformedCountField.setAccessible(true);
                }
                if (checkSelect != null) {
                    checkSelect.setAccessible(true);
                    for (int round = 0; round < 4 && Mixins.getUnvisitedCount() > 0; round++) {
                        if (isProcessorReEntranceLocked(processor)) break;
                        if (transformedCountField != null && transformedCountField.getInt(processor) != 0) break;
                        invokeCheckSelectUnderReEntranceLock(processor, checkSelect);
                        reverted.addAll(ArtynisPatchInstaller.adaptLateFabricMixinsAndGetReverted());
                    }
                }
            }
            return reverted;
        } catch (InvocationTargetException ite) {
            Throwable cause = ite.getTargetException() != null ? ite.getTargetException() : ite;
            if (cause instanceof RuntimeException re) throw re;
            if (cause instanceof Error err) throw err;
            throw new RuntimeException("Failed during pre-select late Mixin adaptation", cause);
        } catch (RuntimeException | Error e) {
            throw e;
        } catch (Throwable t) {
            LOGGER.warn("Failed to run pre-select late Mixin adaptation: {}", t.toString());
            return Collections.emptySet();
        } finally {
            ADAPTING_UNVISITED.set(Boolean.FALSE);
        }
    }

    private static void invokeCheckSelectUnderReEntranceLock(Object processor, Method checkSelect) throws Exception {
        Object lock = getProcessorReEntranceLock(processor);
        if (lock == null) {
            checkSelect.invoke(processor, MixinEnvironment.getCurrentEnvironment());
            return;
        }
        Method pushMethod = lock.getClass().getMethod("push");
        Method checkMethod = lock.getClass().getMethod("check");
        Method popMethod = lock.getClass().getMethod("pop");
        pushMethod.invoke(lock);
        try {
            if (!Boolean.TRUE.equals(checkMethod.invoke(lock))) {
                checkSelect.invoke(processor, MixinEnvironment.getCurrentEnvironment());
            }
        } finally {
            popMethod.invoke(lock);
        }
    }

    private static Object getProcessorReEntranceLock(Object processor) {
        try {
            Field lockField = findField(processor.getClass(), "lock");
            if (lockField == null) return null;
            lockField.setAccessible(true);
            return lockField.get(processor);
        } catch (Throwable t) {
            return null;
        }
    }

    private static boolean isProcessorReEntranceLocked(Object processor) {
        try {
            Object lock = getProcessorReEntranceLock(processor);
            if (lock == null) return false;
            Method getDepth = lock.getClass().getMethod("getDepth");
            Object depth = getDepth.invoke(lock);
            return depth instanceof Integer d && d > 0;
        } catch (Throwable t) {
            return false;
        }
    }

    private static Method findCheckSelectMethod(Class<?> cls) {
        Class<?> cur = cls;
        while (cur != null) {
            try {
                return cur.getDeclaredMethod("checkSelect", MixinEnvironment.class);
            } catch (NoSuchMethodException e) {
                cur = cur.getSuperclass();
            }
        }
        return null;
    }

    private static Field findField(Class<?> cls, String name) {
        Class<?> cur = cls;
        while (cur != null) {
            try {
                return cur.getDeclaredField(name);
            } catch (NoSuchFieldException e) {
                LOGGER.debug("Field {} not declared on {}, walking superclass: {}", name, cur.getName(), e.toString());
                cur = cur.getSuperclass();
            }
        }
        return null;
    }

    @Override
    public ErrorAction onPrepareError(IMixinConfig config, Throwable th, IMixinInfo mixin, ErrorAction action) {
        markChainReported(th);
        recordAndLog("prepare", config, th, mixin, null);
        if (isAuditCollectAllMode()) {
            return ErrorAction.WARN;
        }
        return action;
    }

    private static final class ArtynisTransformerHandler implements InvocationHandler {
        private final IMixinTransformer original;
        private final ClassLoader knotClassLoader;

        ArtynisTransformerHandler(IMixinTransformer original, ClassLoader knotClassLoader) {
            this.original = original;
            this.knotClassLoader = knotClassLoader;
        }

        @Override
        public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
            String mName = method.getName();
            if (method.getDeclaringClass() == Object.class) {
                if ("equals".equals(mName)) {
                    return args != null && args.length == 1 && proxy == args[0];
                }
                if ("hashCode".equals(mName)) {
                    return System.identityHashCode(proxy);
                }
                if ("toString".equals(mName)) {
                    return "ArtynisWrappedMixinTransformer[" + original + "]";
                }
            }
            String targetCls = null;
            boolean isSelectTriggerOnly = false;
            if ("transformClassBytes".equals(mName) && args != null && args.length >= 3) {
                if (args[0] instanceof String s && !s.isEmpty()) {
                    targetCls = s;
                } else if (args[1] instanceof String s2 && !s2.isEmpty()) {
                    targetCls = s2;
                }
            } else if ("transformClass".equals(mName) && args != null && args.length >= 3 && args[1] instanceof String s) {
                targetCls = s;
            } else if (("couldTransformClass".equals(mName) || "generateClass".equals(mName))
                    && args != null && args.length >= 2 && args[1] instanceof String s) {
                targetCls = s;
                isSelectTriggerOnly = true;
            }

            if (targetCls == null || isSelectTriggerOnly) {
                synchronized (original) {
                    if (isSelectTriggerOnly) {
                        adaptUnvisitedFabricMixinsBeforeSelect(original);
                    }
                    try {
                        return method.invoke(original, args);
                    } catch (InvocationTargetException ite) {
                        throw ite.getTargetException();
                    }
                }
            }

            // Hold original's intrinsic monitor across the transform attempt, reactive
            // fallback ClassInfo/LVT eviction, and retry so concurrent classloading
            // threads cannot mutate unsynchronized Sponge Mixin caches mid-eviction.
            synchronized (original) {
                Object[] curArgs = args;
                Set<String> newlyRevertedPreSelect = adaptUnvisitedFabricMixinsBeforeSelect(original);
                if (!newlyRevertedPreSelect.isEmpty()
                        && newlyRevertedPreSelect.contains(targetCls.replace('.', '/'))) {
                    byte[] freshTargetBytes = ArtynisPatchInstaller.getCurrentPatchedClassBytes(targetCls);
                    if (freshTargetBytes != null) {
                        freshTargetBytes = applyFabricPreMixinTransform(targetCls, freshTargetBytes);
                        if (curArgs[2] instanceof byte[]) {
                            curArgs = new Object[]{curArgs[0], curArgs[1], freshTargetBytes};
                        } else if (curArgs[2] instanceof ClassNode cn) {
                            resetClassNode(cn, freshTargetBytes);
                        }
                    }
                }
                while (true) {
                    List<PendingApplyFailure> attemptFailures = new ArrayList<>(1);
                    List<PendingApplyFailure> prevScope = REACTIVE_ATTEMPT_FAILURES.get();
                    REACTIVE_ATTEMPT_FAILURES.set(attemptFailures);
                    try {
                        Object result = method.invoke(original, curArgs);
                        flushPendingApplyFailures(attemptFailures);
                        return result;
                    } catch (InvocationTargetException ite) {
                        Throwable targetEx = ite.getTargetException();
                        VanillaFallbackManager vfm = VanillaFallbackManager.active();
                        byte[] revertedBytes = vfm != null
                                ? vfm.tryReactiveFallback(targetCls, targetEx, knotClassLoader) : null;
                        if (revertedBytes != null) {
                            revertedBytes = applyFabricPreMixinTransform(targetCls, revertedBytes);
                            if (curArgs[2] instanceof byte[]) {
                                curArgs = new Object[]{curArgs[0], curArgs[1], revertedBytes};
                                continue;
                            } else if (curArgs[2] instanceof ClassNode cn) {
                                resetClassNode(cn, revertedBytes);
                                continue;
                            }
                        }
                        flushPendingApplyFailures(attemptFailures);
                        reportUncaughtTransformError(targetCls, targetEx, knotClassLoader);
                        throw targetEx;
                    } finally {
                        if (prevScope == null) {
                            REACTIVE_ATTEMPT_FAILURES.remove();
                        } else {
                            REACTIVE_ATTEMPT_FAILURES.set(prevScope);
                        }
                    }
                }
            }
        }
    }

    private static void flushPendingApplyFailures(List<PendingApplyFailure> pending) {
        if (pending == null || pending.isEmpty()) return;
        for (PendingApplyFailure pf : pending) {
            markChainReported(pf.th());
            recordAndLog("apply", pf.config(), pf.th(), pf.mixin(), pf.targetClassName());
        }
    }

    private static byte[] applyFabricPreMixinTransform(String targetCls, byte[] rawBytes) {
        if (rawBytes == null || targetCls == null || targetCls.isEmpty()) {
            return rawBytes;
        }
        try {
            net.fabricmc.loader.impl.launch.FabricLauncher launcher =
                    net.fabricmc.loader.impl.launch.FabricLauncherBase.getLauncher();
            if (launcher == null) {
                return rawBytes;
            }
            net.fabricmc.loader.impl.FabricLoaderImpl loader = net.fabricmc.loader.impl.FabricLoaderImpl.INSTANCE;
            if (loader == null || loader.tryGetGameProvider() == null) {
                return rawBytes;
            }
            return net.fabricmc.loader.impl.transformer.FabricTransformer.transform(
                    launcher.isDevelopment(),
                    launcher.getEnvironmentType(),
                    targetCls.replace('/', '.'),
                    rawBytes
            );
        } catch (Throwable t) {
            LOGGER.debug("FabricTransformer pre-Mixin pass skipped for {}: {}", targetCls, t.toString());
            return rawBytes;
        }
    }

    private static void resetClassNode(ClassNode cn, byte[] cleanBytes) {
        ClassNode fresh = new ClassNode();
        new ClassReader(cleanBytes).accept(fresh, 0);
        cn.version = fresh.version;
        cn.access = fresh.access;
        cn.name = fresh.name;
        cn.signature = fresh.signature;
        cn.superName = fresh.superName;
        cn.interfaces = fresh.interfaces;
        cn.sourceFile = fresh.sourceFile;
        cn.sourceDebug = fresh.sourceDebug;
        cn.module = fresh.module;
        cn.outerClass = fresh.outerClass;
        cn.outerMethod = fresh.outerMethod;
        cn.outerMethodDesc = fresh.outerMethodDesc;
        cn.visibleAnnotations = fresh.visibleAnnotations;
        cn.invisibleAnnotations = fresh.invisibleAnnotations;
        cn.visibleTypeAnnotations = fresh.visibleTypeAnnotations;
        cn.invisibleTypeAnnotations = fresh.invisibleTypeAnnotations;
        cn.attrs = fresh.attrs;
        cn.innerClasses = fresh.innerClasses;
        cn.nestHostClass = fresh.nestHostClass;
        cn.nestMembers = fresh.nestMembers;
        cn.permittedSubclasses = fresh.permittedSubclasses;
        cn.recordComponents = fresh.recordComponents;
        cn.fields = fresh.fields;
        cn.methods = fresh.methods;
    }

    @Override
    public ErrorAction onApplyError(String targetClassName, Throwable th, IMixinInfo mixin, ErrorAction action) {
        IMixinConfig cfg = mixin != null ? mixin.getConfig() : null;
        List<PendingApplyFailure> pending = REACTIVE_ATTEMPT_FAILURES.get();
        if (pending != null && !isAuditCollectAllMode()) {
            pending.add(new PendingApplyFailure(cfg, th, mixin, targetClassName));
            return action;
        }
        markChainReported(th);
        recordAndLog("apply", cfg, th, mixin, targetClassName);
        if (isAuditCollectAllMode()) {
            return ErrorAction.WARN;
        }
        return action;
    }

    private static boolean isAuditCollectAllMode() {
        return Boolean.parseBoolean(System.getProperty("artynis.audit.collectAll", "false"));
    }

    private static void markChainReported(Throwable th) {
        if (th == null) return;
        synchronized (REPORTED_THROWABLES) {
            Throwable cur = th;
            int depth = 0;
            while (cur != null && depth++ < 8) {
                REPORTED_THROWABLES.add(cur);
                cur = cur.getCause();
            }
        }
    }

    private static boolean claimChainForReporting(Throwable th) {
        if (th == null) return false;
        synchronized (REPORTED_THROWABLES) {
            Throwable cur = th;
            int depth = 0;
            while (cur != null && depth++ < 8) {
                if (REPORTED_THROWABLES.contains(cur)) {
                    return false;
                }
                cur = cur.getCause();
            }
            cur = th;
            depth = 0;
            while (cur != null && depth++ < 8) {
                REPORTED_THROWABLES.add(cur);
                cur = cur.getCause();
            }
            return true;
        }
    }

    static void reportUncaughtTransformError(String targetClassName, Throwable th, ClassLoader cl) {
        if (!claimChainForReporting(th)) {
            return;
        }

        String msg = fullThrowableMessage(th);
        String cfgName = "<unknown-config>";
        String mixinShort = "<unknown-mixin>";
        String modId = "<unknown-mod>";
        Matcher cm = IN_CONFIG_MIXIN_RE.matcher(msg);
        if (cm.find()) {
            cfgName = cm.group(1);
            mixinShort = cm.group(2);
            if (cm.group(3) != null && !cm.group(3).isEmpty()) {
                modId = cm.group(3);
            }
        }

        IMixinConfig matchedCfg = findMixinConfig(cfgName);
        if ("<unknown-mod>".equals(modId)) {
            if (CONFIG_TO_MOD_ID.containsKey(cfgName)) {
                modId = CONFIG_TO_MOD_ID.get(cfgName);
            } else if (matchedCfg != null) {
                modId = resolveModId(matchedCfg);
            }
        }

        String mixinFullClass = resolveFullMixinClass(matchedCfg, cfgName, mixinShort, cl);
        String targetCls = (targetClassName != null && !targetClassName.isEmpty())
                ? targetClassName : extractTargetClass(msg, null);
        if (targetCls == null || targetCls.isEmpty()) {
            targetCls = "<unknown-target>";
        }

        Throwable root = deepestCause(th);
        String exName = root != null ? root.getClass().getName() : th.getClass().getName();

        FailureClassification cls = classifyFailure(targetCls, msg, activeConflictMethods);
        if (CATEGORY_OTHER.equals(cls.category()) && !"<unknown-mixin>".equals(mixinFullClass)) {
            FailureClassification inspected = classifyFromMixinBytecode(
                    targetCls, mixinFullClass, cfgName, msg, cl, activeConflictMethods
            );
            if (inspected != null && (CATEGORY_CONFLICT_METHOD.equals(inspected.category()) || cls.targetMethodHint().isEmpty())) {
                cls = inspected;
            }
        }

        RECORDED.add(new MixinFailureRecord(
                "apply", cls.category(), cls.matchedConflict(), modId, cfgName, mixinFullClass,
                targetCls, cls.targetMethodHint(), exName, msg
        ));
        LOGGER.error("[ArtynisRotcennoc] MIXIN_FAILURE category={} phase=apply mod={} config={} mixin={} target={} method={} conflict={} error={}: {}",
                cls.category(), modId, cfgName, mixinFullClass, targetCls,
                cls.targetMethodHint(), cls.matchedConflict().isEmpty() ? "none" : cls.matchedConflict(),
                exName, msg);
    }

    private static IMixinConfig findMixinConfig(String cfgName) {
        if (cfgName == null || cfgName.startsWith("<")) return null;
        try {
            for (IMixinConfig c : MixinAutoAdapter.collectAllRegisteredConfigs()) {
                if (cfgName.equals(c.getName())) {
                    return c;
                }
            }
        } catch (Throwable t) {
            LOGGER.debug("Failed to inspect registered Mixin configs for {}: {}", cfgName, t.toString());
        }
        return null;
    }

    private static String resolveFullMixinClass(IMixinConfig cfg, String cfgName, String mixinShort, ClassLoader cl) {
        if (mixinShort == null || mixinShort.startsWith("<")) return "<unknown-mixin>";
        String pkg = null;
        if (cfg != null && cfg.getMixinPackage() != null && !cfg.getMixinPackage().isEmpty()) {
            pkg = cfg.getMixinPackage();
        } else if (cl != null && cfgName != null && !cfgName.startsWith("<")) {
            try (InputStream is = cl.getResourceAsStream(cfgName)) {
                if (is != null) {
                    JsonObject obj = JsonParser.parseString(new String(is.readAllBytes(), StandardCharsets.UTF_8)).getAsJsonObject();
                    if (obj.has("package") && obj.get("package").isJsonPrimitive()) {
                        pkg = obj.get("package").getAsString();
                    }
                }
            } catch (Throwable t) {
                LOGGER.debug("Failed to read mixin package from config {}: {}", cfgName, t.toString());
            }
        }
        if (pkg != null && !pkg.isEmpty()) {
            String prefix = pkg.endsWith(".") ? pkg : (pkg + ".");
            if (mixinShort.startsWith(prefix)) {
                return mixinShort;
            }
            return prefix + mixinShort;
        }
        return mixinShort;
    }

    /**
     * Resolves an exact Intermediary {@code owner#method(desc)} hint from a Mixin error message by
     * inspecting the failing Mixin's bytecode and refmap (used by VanillaFallbackManager Layer B
     * so reactive fallback reverts only the single failing method rather than the entire class).
     */
    public static String resolveTargetMethodFromError(String targetClassName, String msg, ClassLoader cl) {
        if (msg == null) return null;
        Matcher cm = IN_CONFIG_MIXIN_RE.matcher(msg);
        if (!cm.find()) return null;
        String cfgName = cm.group(1);
        String mixinShort = cm.group(2);
        IMixinConfig matchedCfg = findMixinConfig(cfgName);
        String mixinFull = resolveFullMixinClass(matchedCfg, cfgName, mixinShort, cl);
        if (mixinFull == null || mixinFull.startsWith("<")) return null;
        FailureClassification fc = classifyFromMixinBytecode(
                targetClassName, mixinFull, cfgName, msg, cl, Collections.emptySet()
        );
        return (fc != null && fc.targetMethodHint() != null && !fc.targetMethodHint().isEmpty())
                ? fc.targetMethodHint() : null;
    }

    static FailureClassification classifyFromMixinBytecode(
            String targetClassName,
            String mixinFullClass,
            String cfgName,
            String errorMessage,
            ClassLoader cl,
            Set<String> conflicts
    ) {
        if (mixinFullClass == null || mixinFullClass.startsWith("<")) return null;
        String callbackName = null;
        String callbackDesc = null;
        Matcher cb = CALLBACK_METHOD_RE.matcher(errorMessage != null ? errorMessage : "");
        if (cb.find()) {
            if (cb.group(1) != null) {
                callbackName = cb.group(1);
                callbackDesc = cb.group(2);
            } else {
                callbackName = cb.group(3);
                callbackDesc = cb.group(4);
            }
        }
        String mixinInternal = mixinFullClass.replace('.', '/');
        String mixinDot = mixinInternal.replace('/', '.');
        try {
            byte[] mixinBytes = ArtynisPatchInstaller.getCurrentPatchedClassBytes(mixinDot);
            if (mixinBytes == null) {
                if (cl == null) return null;
                try (InputStream is = cl.getResourceAsStream(mixinInternal + ".class")) {
                    if (is == null) return null;
                    mixinBytes = is.readAllBytes();
                }
            }
            ClassNode cn = new ClassNode();
            new ClassReader(mixinBytes).accept(cn, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
            Map<String, String> refmapEntries = loadRefmapForMixin(cfgName, mixinInternal, cl);
            return classifyFromMixinClassNode(targetClassName, cn, callbackName, callbackDesc, refmapEntries, conflicts);
        } catch (Throwable t) {
            LOGGER.debug("Failed to inspect mixin bytecode for {}: {}", mixinFullClass, t.toString());
            return null;
        }
    }

    public static FailureClassification classifyFromMixinClassNode(
            String targetClassName,
            ClassNode mixinCn,
            String callbackName,
            String callbackDesc,
            Map<String, String> refmapEntries,
            Set<String> conflicts
    ) {
        if (mixinCn == null || mixinCn.methods == null) return null;
        String targetInternal = (targetClassName != null && !targetClassName.startsWith("<"))
                ? targetClassName.replace('.', '/') : "";

        List<String> candidateTargets = new ArrayList<>();
        for (MethodNode mn : mixinCn.methods) {
            if (callbackName != null && !callbackName.equals(mn.name)) continue;
            if (callbackDesc != null && !callbackDesc.equals(mn.desc)) continue;
            extractInjectorMethodTargets(mn.visibleAnnotations, candidateTargets);
            extractInjectorMethodTargets(mn.invisibleAnnotations, candidateTargets);
        }
        if (candidateTargets.isEmpty() && callbackName != null) {
            // Fallback: match by method name alone if descriptor was transformed by Mixin
            for (MethodNode mn : mixinCn.methods) {
                if (!callbackName.equals(mn.name)) continue;
                extractInjectorMethodTargets(mn.visibleAnnotations, candidateTargets);
                extractInjectorMethodTargets(mn.invisibleAnnotations, candidateTargets);
            }
        }
        if (candidateTargets.isEmpty()) return null;

        String firstHint = "";
        for (String raw : candidateTargets) {
            String resolved = (refmapEntries != null && refmapEntries.containsKey(raw))
                    ? refmapEntries.get(raw) : raw;
            String owner = targetInternal;
            String member = resolved;
            if (member.startsWith("L") && member.contains(";")) {
                int semi = member.indexOf(';');
                owner = member.substring(1, semi);
                member = member.substring(semi + 1);
            }
            int paren = member.indexOf('(');
            String mName = paren >= 0 ? member.substring(0, paren) : member;
            String mDesc = paren >= 0 ? member.substring(paren) : "";
            String hint = owner.isEmpty() ? member : (owner + "#" + member);
            if (firstHint.isEmpty()) firstHint = hint;

            String match = findMatchingConflict(owner, mName, mDesc, conflicts);
            if (!match.isEmpty()) {
                return new FailureClassification(CATEGORY_CONFLICT_METHOD, match, hint);
            }
        }
        return new FailureClassification(CATEGORY_OTHER, "", firstHint);
    }

    @SuppressWarnings("unchecked")
    private static void extractInjectorMethodTargets(List<AnnotationNode> anns, List<String> out) {
        if (anns == null) return;
        for (AnnotationNode an : anns) {
            if (!INJECTOR_ANNOTATION_DESCS.contains(an.desc) || an.values == null) continue;
            for (int i = 0; i + 1 < an.values.size(); i += 2) {
                if ("method".equals(an.values.get(i))) {
                    Object val = an.values.get(i + 1);
                    if (val instanceof String s && !s.isEmpty()) {
                        out.add(s);
                    } else if (val instanceof List<?> list) {
                        for (Object item : list) {
                            if (item instanceof String s && !s.isEmpty()) {
                                out.add(s);
                            }
                        }
                    }
                }
            }
        }
    }

    private static Map<String, String> loadRefmapForMixin(String cfgName, String mixinInternal, ClassLoader cl) {
        if (cl == null || cfgName == null || cfgName.startsWith("<")) return Collections.emptyMap();
        try (InputStream is = cl.getResourceAsStream(cfgName)) {
            if (is == null) return Collections.emptyMap();
            JsonObject cfgObj = JsonParser.parseString(new String(is.readAllBytes(), StandardCharsets.UTF_8)).getAsJsonObject();
            if (!cfgObj.has("refmap") || !cfgObj.get("refmap").isJsonPrimitive()) return Collections.emptyMap();
            String rmPath = cfgObj.get("refmap").getAsString();
            if (rmPath.startsWith("/")) rmPath = rmPath.substring(1);
            try (InputStream rmIs = cl.getResourceAsStream(rmPath)) {
                if (rmIs == null) return Collections.emptyMap();
                JsonObject rmObj = JsonParser.parseString(new String(rmIs.readAllBytes(), StandardCharsets.UTF_8)).getAsJsonObject();
                JsonObject section = null;
                if (rmObj.has("data") && rmObj.get("data").isJsonObject()) {
                    JsonObject data = rmObj.getAsJsonObject("data");
                    if (data.has("named:intermediary") && data.get("named:intermediary").isJsonObject()) {
                        section = data.getAsJsonObject("named:intermediary");
                    }
                }
                if (section == null && rmObj.has("mappings") && rmObj.get("mappings").isJsonObject()) {
                    section = rmObj.getAsJsonObject("mappings");
                }
                if (section != null && section.has(mixinInternal) && section.get(mixinInternal).isJsonObject()) {
                    Map<String, String> out = new ConcurrentHashMap<>();
                    for (Map.Entry<String, JsonElement> e : section.getAsJsonObject(mixinInternal).entrySet()) {
                        if (e.getValue().isJsonPrimitive()) {
                            out.put(e.getKey(), e.getValue().getAsString());
                        }
                    }
                    return out;
                }
            }
        } catch (Throwable t) {
            LOGGER.debug("Failed to load refmap for {} ({}): {}", mixinInternal, cfgName, t.toString());
        }
        return Collections.emptyMap();
    }

    private static Throwable deepestCause(Throwable th) {
        Throwable cur = th;
        int depth = 0;
        while (cur != null && cur.getCause() != null && cur.getCause() != cur && depth++ < 8) {
            cur = cur.getCause();
        }
        return cur;
    }

    private static void recordAndLog(String phase, IMixinConfig config, Throwable th, IMixinInfo mixin, String targetClassName) {
        String modId = resolveModId(config);
        String cfgName = config != null ? config.getName() : "<unknown-config>";
        String mixinCls = mixin != null ? mixin.getClassName() : "<unknown-mixin>";
        String msg = fullThrowableMessage(th);
        String targetCls = targetClassName;
        if (targetCls == null || targetCls.isEmpty()) {
            targetCls = extractTargetClass(msg, mixin);
        }
        if (targetCls == null || targetCls.isEmpty()) {
            targetCls = "<unknown-target>";
        }
        String exName = th != null ? th.getClass().getName() : "<none>";

        FailureClassification cls = classifyFailure(targetCls, msg, activeConflictMethods);
        if (CATEGORY_OTHER.equals(cls.category()) && !"<unknown-mixin>".equals(mixinCls)) {
            FailureClassification inspected = classifyFromMixinBytecode(
                    targetCls, mixinCls, cfgName, msg, ArtynisMixinErrorHandler.class.getClassLoader(), activeConflictMethods
            );
            if (inspected != null && (CATEGORY_CONFLICT_METHOD.equals(inspected.category()) || cls.targetMethodHint().isEmpty())) {
                cls = inspected;
            }
        }

        RECORDED.add(new MixinFailureRecord(
                phase, cls.category(), cls.matchedConflict(), modId, cfgName, mixinCls,
                targetCls, cls.targetMethodHint(), exName, msg
        ));
        LOGGER.error("[ArtynisRotcennoc] MIXIN_FAILURE category={} phase={} mod={} config={} mixin={} target={} method={} conflict={} error={}: {}",
                cls.category(), phase, modId, cfgName, mixinCls, targetCls,
                cls.targetMethodHint(), cls.matchedConflict().isEmpty() ? "none" : cls.matchedConflict(),
                exName, msg);
    }

    public static FailureClassification classifyFailure(
            String targetClassName,
            String message,
            Set<String> conflicts
    ) {
        String msg = message != null ? message : "";
        String targetInternal = (targetClassName != null && !targetClassName.startsWith("<"))
                ? targetClassName.replace('.', '/') : "";

        String targetOwnerHint = "";
        String firstColonHint = "";
        Matcher m1 = CLASS_COLON_METHOD_RE.matcher(msg);
        while (m1.find()) {
            if (isAnnotationColonToken(msg, m1.start(1))) {
                continue;
            }
            String owner = m1.group(1).replace('.', '/');
            String method = m1.group(2);
            String desc = m1.group(3) != null ? m1.group(3) : "";
            String hint = owner + "#" + method + desc;
            String match = findMatchingConflict(owner, method, desc, conflicts);
            if (!match.isEmpty()) {
                return new FailureClassification(CATEGORY_CONFLICT_METHOD, match, hint);
            }
            if (!targetInternal.isEmpty() && targetInternal.equals(owner) && targetOwnerHint.isEmpty()) {
                targetOwnerHint = hint;
            }
            if (firstColonHint.isEmpty()) {
                firstColonHint = hint;
            }
        }

        String quotedHint = "";
        Matcher m2 = TARGET_METHOD_QUOTE_RE.matcher(msg);
        if (m2.find()) {
            String token = m2.group(1);
            int paren = token.indexOf('(');
            String method = paren >= 0 ? token.substring(0, paren) : token;
            String desc = paren >= 0 ? token.substring(paren) : "";
            quotedHint = targetInternal.isEmpty() ? token : (targetInternal + "#" + token);
            if (!targetInternal.isEmpty()) {
                String match = findMatchingConflict(targetInternal, method, desc, conflicts);
                if (!match.isEmpty()) {
                    return new FailureClassification(CATEGORY_CONFLICT_METHOD, match, quotedHint);
                }
            }
        }

        String bestHint = !targetOwnerHint.isEmpty()
                ? targetOwnerHint
                : (!quotedHint.isEmpty() ? quotedHint : firstColonHint);
        return new FailureClassification(CATEGORY_OTHER, "", bestHint);
    }

    private static String findMatchingConflict(
            String ownerInternal,
            String methodName,
            String desc,
            Set<String> conflicts
    ) {
        if (conflicts == null || conflicts.isEmpty() || ownerInternal.isEmpty() || methodName.isEmpty()) {
            return "";
        }
        if (desc != null && !desc.isEmpty()) {
            String exact = ownerInternal + "#" + methodName + desc;
            if (conflicts.contains(exact)) {
                return exact;
            }
        }
        String prefix = ownerInternal + "#" + methodName + "(";
        for (String c : conflicts) {
            if (c.startsWith(prefix)) {
                return c;
            }
        }
        return "";
    }

    private static String resolveModId(IMixinConfig config) {
        if (config == null) return "<unknown-mod>";
        String reg = CONFIG_TO_MOD_ID.get(config.getName());
        if (reg != null && !reg.isEmpty()) {
            return reg;
        }
        for (String key : new String[]{"fabric-modId", "fabric-mod-id", "modId"}) {
            try {
                Object dec = config.getDecoration(key);
                if (dec != null) return String.valueOf(dec);
            } catch (Throwable t) {
                LOGGER.debug("Failed to read Mixin config decoration '{}' on {}: {}", key, config.getName(), t.toString());
            }
        }
        return config.getName();
    }

    private static boolean isAnnotationColonToken(String msg, int start) {
        if (msg == null || start <= 0) {
            return false;
        }
        int idx = start - 1;
        if (msg.charAt(idx) == '@') {
            return true;
        }
        if (msg.charAt(idx) == ']') {
            int open = msg.lastIndexOf('[', idx);
            if (open > 0) {
                int p = open - 1;
                while (p >= 0 && (Character.isLetterOrDigit(msg.charAt(p)) || msg.charAt(p) == '_' || msg.charAt(p) == '.')) {
                    p--;
                }
                if (p >= 0 && msg.charAt(p) == '@') {
                    return true;
                }
            }
        }
        return false;
    }

    private static String extractTargetClass(String msg, IMixinInfo mixin) {
        if (msg != null) {
            Matcher m = TARGET_CLASS_NOT_FOUND_RE.matcher(msg);
            if (m.find()) {
                return m.group(1).replace('/', '.');
            }
            Matcher m2 = CLASS_COLON_METHOD_RE.matcher(msg);
            while (m2.find()) {
                if (isAnnotationColonToken(msg, m2.start(1))) {
                    continue;
                }
                return m2.group(1).replace('/', '.');
            }
        }
        if (mixin != null) {
            try {
                List<String> targets = mixin.getTargetClasses();
                if (targets != null && !targets.isEmpty()) {
                    return targets.get(0).replace('/', '.');
                }
            } catch (Throwable t) {
                LOGGER.debug("Failed to query mixin target classes for {}: {}", mixin.getClassName(), t.toString());
            }
        }
        return "";
    }

    private static String fullThrowableMessage(Throwable th) {
        if (th == null) return "";
        StringBuilder sb = new StringBuilder();
        Throwable cur = th;
        int depth = 0;
        while (cur != null && depth < 6) {
            if (cur.getMessage() != null && !cur.getMessage().isEmpty()) {
                if (!sb.isEmpty()) sb.append(" | caused by: ");
                sb.append(cur.getMessage());
            }
            for (Throwable sup : cur.getSuppressed()) {
                if (sup != null && sup.getMessage() != null && !sup.getMessage().isEmpty()) {
                    if (!sb.isEmpty()) sb.append(" | suppressed: ");
                    sb.append(sup.getClass().getSimpleName()).append(": ").append(sup.getMessage());
                    Throwable sc = sup.getCause();
                    int sDepth = 0;
                    while (sc != null && sDepth++ < 4) {
                        if (sc.getMessage() != null && !sc.getMessage().isEmpty()) {
                            sb.append(" -> ").append(sc.getClass().getSimpleName()).append(": ").append(sc.getMessage());
                        }
                        sc = sc.getCause();
                    }
                }
            }
            cur = cur.getCause();
            depth++;
        }
        return sb.toString();
    }
}
