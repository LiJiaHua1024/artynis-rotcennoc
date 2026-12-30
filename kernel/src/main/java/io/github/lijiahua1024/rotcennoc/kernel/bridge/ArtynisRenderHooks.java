package io.github.lijiahua1024.rotcennoc.kernel.bridge;

import io.github.lijiahua1024.rotcennoc.kernel.api.compat.CompatHooks;

import java.util.function.BooleanSupplier;
import java.util.function.Function;

/**
 * Public render hook constants and query helpers backed by {@link CompatHooks} (D15, D30).
 *
 * <p>Allows {@code patches/} and {@link ArtynisFrapiBridge} to query optional shader/renderer
 * state (such as active shadow passes or shader-pack block render-layer overrides) registered by
 * {@code compat/} adapters without referencing any third-party mod classes or IDs in {@code kernel/}
 * or {@code patches/}.
 */
public final class ArtynisRenderHooks {
    /**
     * Hook ID for {@link BooleanSupplier} predicates returning {@code true} while an external
     * shader pipeline is rendering a shadow pass (used to suppress duplicate terrain stage events).
     */
    public static final String HOOK_IS_SHADOW_PASS = "artynis:render/is_shadow_pass";

    /**
     * Hook ID for {@link Function}{@code <Object, Object>} callbacks mapping a {@code BlockState}
     * to an overridden {@code RenderType} (or {@code Iterable<RenderType>}), or {@code null} when
     * no external block-layer override applies.
     */
    public static final String HOOK_BLOCK_LAYER_OVERRIDE = "artynis:render/block_layer_override";

    private ArtynisRenderHooks() {}

    /**
     * Returns {@code true} if any active {@code compat/} adapter registered a
     * {@link #HOOK_IS_SHADOW_PASS} predicate that currently evaluates to {@code true}.
     */
    public static boolean isShadowPass() {
        return CompatHooks.anyBoolean(HOOK_IS_SHADOW_PASS);
    }

    /**
     * Queries registered {@link #HOOK_BLOCK_LAYER_OVERRIDE} functions in registration order and
     * returns the first non-null override (a {@code RenderType} or {@code Iterable<RenderType>}),
     * or {@code null} if none applies.
     */
    @SuppressWarnings({"rawtypes", "unchecked"})
    public static Object queryBlockLayerOverride(Object blockState) {
        if (blockState == null) {
            return null;
        }
        for (Function fn : CompatHooks.getAll(HOOK_BLOCK_LAYER_OVERRIDE, Function.class)) {
            Object res = fn.apply(blockState);
            if (res != null) {
                return res;
            }
        }
        return null;
    }
}
