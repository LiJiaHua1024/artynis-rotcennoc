package io.github.lijiahua1024.rotcennoc.kernel.api.compat;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BooleanSupplier;

/**
 * Thread-safe public runtime hook registry shared between {@code compat/} adapters and
 * {@code kernel/} / {@code patches/} without introducing third-party mod references into core code
 * (D15, D30). For example, a shader-mod compat adapter can register a shadow-pass predicate under
 * a documented hook ID that patches query via {@link #anyBoolean(String)}.
 */
public final class CompatHooks {
    private record HookKey(String id, Class<?> type) {}

    private static final Map<HookKey, CopyOnWriteArrayList<Object>> HOOKS = new ConcurrentHashMap<>();

    private CompatHooks() {}

    public static <T> void register(String hookId, Class<T> hookType, T implementation) {
        Objects.requireNonNull(hookId, "hookId");
        Objects.requireNonNull(hookType, "hookType");
        Objects.requireNonNull(implementation, "implementation");
        if (hookId.isBlank()) {
            throw new IllegalArgumentException("hookId must not be blank");
        }
        if (!hookType.isInstance(implementation)) {
            throw new IllegalArgumentException("Implementation " + implementation.getClass().getName()
                    + " does not implement " + hookType.getName());
        }
        HOOKS.computeIfAbsent(new HookKey(hookId, hookType), k -> new CopyOnWriteArrayList<>())
                .add(implementation);
    }

    @SuppressWarnings("unchecked")
    public static <T> List<T> getAll(String hookId, Class<T> hookType) {
        if (hookId == null || hookType == null) return List.of();
        CopyOnWriteArrayList<Object> list = HOOKS.get(new HookKey(hookId, hookType));
        if (list == null || list.isEmpty()) return List.of();
        return Collections.unmodifiableList((List<T>) List.copyOf(list));
    }

    public static boolean isRegistered(String hookId, Class<?> hookType) {
        if (hookId == null || hookType == null) return false;
        CopyOnWriteArrayList<Object> list = HOOKS.get(new HookKey(hookId, hookType));
        return list != null && !list.isEmpty();
    }

    /**
     * Evaluates all {@link BooleanSupplier} hooks registered under {@code hookId} and returns
     * {@code true} if any supplier returns {@code true}.
     */
    public static boolean anyBoolean(String hookId) {
        for (BooleanSupplier supplier : getAll(hookId, BooleanSupplier.class)) {
            if (supplier.getAsBoolean()) {
                return true;
            }
        }
        return false;
    }

    public static void clearForTest() {
        HOOKS.clear();
    }
}
