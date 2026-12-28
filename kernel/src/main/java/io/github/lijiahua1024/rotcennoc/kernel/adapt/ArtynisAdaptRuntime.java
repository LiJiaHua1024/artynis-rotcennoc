package io.github.lijiahua1024.rotcennoc.kernel.adapt;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Public runtime helpers invoked by generated Mixin adaptation bridge methods:
 * 1. Dynamic Operation<R> binder for @WrapOperation signature adaptation (Rule 1).
 * 2. Optional execution counter for measuring how many rule-adapted injections execute at runtime.
 */
public final class ArtynisAdaptRuntime {
    private static final Logger LOGGER = LoggerFactory.getLogger("artynis-adapt-runtime");
    private static final String OPERATION_CLASS = "com.llamalad7.mixinextras.injector.wrapoperation.Operation";

    private static final ConcurrentHashMap<String, AtomicLong> EXEC_COUNTS = new ConcurrentHashMap<>();
    private static final Set<String> REGISTERED_IDS = ConcurrentHashMap.newKeySet();
    private static final AtomicBoolean SHUTDOWN_HOOK_ADDED = new AtomicBoolean(false);

    private ArtynisAdaptRuntime() {}

    /**
     * Wraps a Forge-site MixinExtras Operation so a vanilla-signature @WrapOperation handler can
     * invoke {@code original.call(vanillaArgs...)}. Matched parameters from {@code vanillaArgs}
     * override the corresponding slots in {@code forgeArgs}; Forge-only extra parameters retain
     * the live values captured at the Forge call site.
     */
    public static Object bindOperation(Object forgeOp, Object[] forgeArgs, int[] forgeToVanillaIdx) {
        if (forgeOp == null) {
            throw new NullPointerException("ArtynisAdaptRuntime.bindOperation received null Operation");
        }
        Class<?> opIface = findOperationInterface(forgeOp.getClass());
        if (opIface == null) {
            throw new IllegalStateException("Object does not implement MixinExtras Operation: " + forgeOp.getClass().getName());
        }
        final Method callMethod;
        try {
            callMethod = opIface.getMethod("call", Object[].class);
        } catch (NoSuchMethodException e) {
            throw new IllegalStateException("Operation interface missing call(Object[])", e);
        }
        final Object[] captured = forgeArgs != null ? forgeArgs.clone() : new Object[0];
        final int[] map = forgeToVanillaIdx != null ? forgeToVanillaIdx : new int[0];

        return Proxy.newProxyInstance(
                opIface.getClassLoader(),
                new Class<?>[]{opIface},
                (proxy, method, args) -> {
                    if ("call".equals(method.getName()) && args != null && args.length == 1 && args[0] instanceof Object[] vArgs) {
                        Object[] callArgs = captured.clone();
                        for (int fi = 0; fi < map.length && fi < callArgs.length; fi++) {
                            int vi = map[fi];
                            if (vi >= 0 && vi < vArgs.length) {
                                callArgs[fi] = vArgs[vi];
                            }
                        }
                        try {
                            return callMethod.invoke(forgeOp, new Object[]{callArgs});
                        } catch (InvocationTargetException ite) {
                            throw ite.getTargetException();
                        }
                    }
                    try {
                        return method.invoke(forgeOp, args);
                    } catch (InvocationTargetException ite) {
                        throw ite.getTargetException();
                    }
                }
        );
    }

    private static Class<?> findOperationInterface(Class<?> cls) {
        Deque<Class<?>> q = new ArrayDeque<>();
        Set<Class<?>> seen = new HashSet<>();
        q.add(cls);
        while (!q.isEmpty()) {
            Class<?> cur = q.poll();
            if (!seen.add(cur)) continue;
            if (OPERATION_CLASS.equals(cur.getName())) return cur;
            for (Class<?> itf : cur.getInterfaces()) q.add(itf);
            if (cur.getSuperclass() != null) q.add(cur.getSuperclass());
        }
        return null;
    }

    public static void registerAdapted(String traceId) {
        if (traceId == null || traceId.isEmpty()) return;
        REGISTERED_IDS.add(traceId);
        EXEC_COUNTS.computeIfAbsent(traceId, k -> new AtomicLong(0L));
        ensureShutdownHook();
    }

    public static void recordExecution(String traceId) {
        if (traceId == null || traceId.isEmpty()) return;
        EXEC_COUNTS.computeIfAbsent(traceId, k -> new AtomicLong(0L)).incrementAndGet();
    }

    public static long getExecutionCount(String traceId) {
        AtomicLong c = EXEC_COUNTS.get(traceId);
        return c != null ? c.get() : 0L;
    }

    public static void resetTraceForTest() {
        REGISTERED_IDS.clear();
        EXEC_COUNTS.clear();
    }

    private static void ensureShutdownHook() {
        if (!MixinAdaptationConfig.isTracingEnabled()) return;
        if (SHUTDOWN_HOOK_ADDED.compareAndSet(false, true)) {
            Runtime.getRuntime().addShutdownHook(new Thread(ArtynisAdaptRuntime::flushTrace, "artynis-adapt-trace-flush"));
        }
    }

    public static void flushTrace() {
        String outStr = MixinAdaptationConfig.traceOutPath();
        if (outStr == null || outStr.isBlank()) return;
        try {
            JsonObject root = new JsonObject();
            JsonArray regArr = new JsonArray();
            List<String> sortedIds = new ArrayList<>(REGISTERED_IDS);
            Collections.sort(sortedIds);
            JsonObject counts = new JsonObject();
            int executed = 0;
            for (String id : sortedIds) {
                regArr.add(id);
                long c = getExecutionCount(id);
                counts.addProperty(id, c);
                if (c > 0) executed++;
            }
            for (Map.Entry<String, AtomicLong> e : EXEC_COUNTS.entrySet()) {
                if (!REGISTERED_IDS.contains(e.getKey())) {
                    counts.addProperty(e.getKey(), e.getValue().get());
                }
            }
            root.addProperty("registered_count", sortedIds.size());
            root.addProperty("executed_count", executed);
            root.addProperty("not_executed_count", sortedIds.size() - executed);
            root.add("registered", regArr);
            root.add("counts", counts);

            Path out = Path.of(outStr).toAbsolutePath();
            if (out.getParent() != null) Files.createDirectories(out.getParent());
            Files.writeString(out, new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create().toJson(root), StandardCharsets.UTF_8);
        } catch (Throwable t) {
            LOGGER.warn("Failed to flush adaptation execution trace to {}: {}", outStr, t.toString());
        }
    }
}
