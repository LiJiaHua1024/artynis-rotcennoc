package io.github.lijiahua1024.rotcennoc.kernel.bridge;

import net.fabricmc.api.EnvType;
import net.fabricmc.loader.api.FabricLoader;

import java.util.function.Supplier;

/**
 * Public kernel SPI bridging Forge {@code IForgeBakedModel} extensions ({@code ModelDataManager},
 * {@code getModelData}, multi-layer {@code ChunkRenderTypeSet}, 5-arg {@code getQuads}, per-layer
 * and per-quad ambient occlusion, and multi-pass {@code getRenderPasses}) onto Fabric's
 * {@code fabric-renderer-api-v1} (FRAPI) without referencing any third-party renderer mod classes
 * (D3, D15, Task 24 B3).
 *
 * <p>All method descriptors on this entry class use pure JDK types ({@code Object}, {@code Supplier})
 * so loading or reflecting on {@code ArtynisFrapiBridge} is namespace-invariant and never triggers
 * linkage errors on dedicated servers, unit-test class loaders, or clients without
 * {@code fabric-renderer-api-v1}.
 */
public final class ArtynisFrapiBridge {
    public static final String FRAPI_RENDER_CONTEXT_RESOURCE =
            "net/fabricmc/fabric/api/renderer/v1/render/RenderContext.class";
    private static final String CLIENT_BAKED_MODEL_INTER_RESOURCE =
            "net/minecraft/class_1087.class";
    private static final String CLIENT_BAKED_MODEL_MOJ_RESOURCE =
            "net/minecraft/client/resources/model/BakedModel.class";

    private static final class ItemBypassState {
        Object bypassedModel;
        boolean probing;
        boolean probeHitBridge;
    }

    private static final ThreadLocal<ItemBypassState> ITEM_BYPASS =
            ThreadLocal.withInitial(ItemBypassState::new);

    private ArtynisFrapiBridge() {}

    /**
     * Returns {@code true} iff running in a client environment where both client model classes and
     * {@code fabric-renderer-api-v1} are present on the runtime class loader.
     */
    public static boolean isFrapiAvailable() {
        if (isDedicatedServerEnv()) {
            return false;
        }
        // Model dispatch calls this for every block and item drawn; a resource lookup each time is
        // too slow. The mods on our own class loader do not change after startup.
        Boolean cached = ownLoaderHasFrapi;
        if (cached == null) {
            cached = isFrapiAvailable(ArtynisFrapiBridge.class.getClassLoader(), false);
            ownLoaderHasFrapi = cached;
        }
        return cached;
    }

    private static volatile Boolean ownLoaderHasFrapi;

    /**
     * ClassLoader-scoped availability check used by remappers and isolated no-FRAPI unit tests.
     */
    public static boolean isFrapiAvailable(ClassLoader cl, boolean isDedicatedServer) {
        if (isDedicatedServer) {
            return false;
        }
        ClassLoader loader = cl != null ? cl : ArtynisFrapiBridge.class.getClassLoader();
        if (loader == null) {
            return false;
        }
        if (loader.getResource(FRAPI_RENDER_CONTEXT_RESOURCE) == null) {
            return false;
        }
        return loader.getResource(CLIENT_BAKED_MODEL_INTER_RESOURCE) != null
                || loader.getResource(CLIENT_BAKED_MODEL_MOJ_RESOURCE) != null;
    }

    /**
     * Returns {@code true} when FRAPI bridging is active for {@code model}.
     */
    public static boolean isBridgeActive(Object model) {
        return model != null && isFrapiAvailable();
    }

    /**
     * Implements {@code FabricBakedModel#isVanillaAdapter()} semantics for bridged Forge models:
     * returns {@code false} when FRAPI bridging is active so FRAPI renderers route through
     * {@link #emitBlockQuads} and {@link #emitItemQuads}, and {@code true} when FRAPI is absent
     * or when {@code ItemRenderer#render} is checking dispatch for this exact model via
     * {@link #beginItemRenderVanillaBypass(Object)}.
     */
    public static boolean isVanillaAdapter(Object model) {
        if (!isBridgeActive(model)) {
            return true;
        }
        ItemBypassState st = ITEM_BYPASS.get();
        if (st.bypassedModel == model) {
            if (st.probing) {
                st.probeHitBridge = true;
            }
            return true;
        }
        return false;
    }

    /**
     * Returns {@code true} iff {@code model}'s {@code FabricBakedModel#isVanillaAdapter()} delegates
     * to this bridge (an Artynis-bridged Forge model rather than a native Fabric custom model).
     */
    public static boolean isBridgedModel(Object model) {
        if (!isBridgeActive(model)) {
            return false;
        }
        ItemBypassState st = ITEM_BYPASS.get();
        Object prev = st.bypassedModel;
        boolean prevProbing = st.probing;
        boolean prevHit = st.probeHitBridge;
        st.bypassedModel = model;
        st.probing = true;
        st.probeHitBridge = false;
        try {
            FrapiEmitterImpl.probeIsVanillaAdapter(model);
            return st.probeHitBridge;
        } finally {
            st.bypassedModel = prev;
            st.probing = prevProbing;
            st.probeHitBridge = prevHit;
        }
    }

    /**
     * Temporarily presents an Artynis-bridged Forge {@code BakedModel} as a vanilla adapter
     * during {@code ItemRenderer#render}'s FRAPI dispatch check so Forge's native item pipeline
     * ({@code isCustomRenderer} BEWLR, {@code getRenderPasses}, exact {@code getRenderTypes}
     * {@code RenderType}s, and compass foil handling) runs instead of lossy FRAPI {@code BlendMode}
     * item rendering. Native Fabric {@code FabricBakedModel} implementations do not hit this bridge
     * and restore the prior state immediately before FRAPI dispatch so early cancellation never
     * leaks bypass state.
     */
    public static void beginItemRenderVanillaBypass(Object model) {
        if (!isBridgeActive(model)) {
            return;
        }
        ItemBypassState st = ITEM_BYPASS.get();
        Object prev = st.bypassedModel;
        st.bypassedModel = model;
        st.probing = true;
        st.probeHitBridge = false;
        boolean hit = false;
        try {
            FrapiEmitterImpl.probeIsVanillaAdapter(model);
            hit = st.probeHitBridge;
        } finally {
            st.probing = false;
            st.probeHitBridge = false;
            if (!hit) {
                st.bypassedModel = prev;
            }
        }
    }

    /**
     * Ends the item-renderer FRAPI bypass scope opened by {@link #beginItemRenderVanillaBypass(Object)}.
     */
    public static void endItemRenderVanillaBypass(Object model) {
        if (model == null) {
            return;
        }
        ItemBypassState st = ITEM_BYPASS.get();
        if (st.bypassedModel == model) {
            st.bypassedModel = null;
        }
    }

    /**
     * Bridges {@code FabricBakedModel#emitBlockQuads} to Forge's 4-arg {@code getModelData},
     * 3-arg {@code getRenderTypes}, 2-arg {@code useAmbientOcclusion}, 5-arg {@code getQuads},
     * and per-quad {@code hasAmbientOcclusion}.
     */
    public static void emitBlockQuads(
            Object model,
            Object blockView,
            Object state,
            Object pos,
            Supplier<?> randomSupplier,
            Object renderContext
    ) {
        if (!isBridgeActive(model) || renderContext == null) {
            return;
        }
        FrapiEmitterImpl.emitBlockQuads(model, blockView, state, pos, randomSupplier, renderContext);
    }

    /**
     * Bridges {@code FabricBakedModel#emitItemQuads} to Forge's {@code getRenderPasses(ItemStack, boolean)}
     * and item {@code getRenderTypes(ItemStack, boolean)}.
     */
    public static void emitItemQuads(
            Object model,
            Object stack,
            Supplier<?> randomSupplier,
            Object renderContext
    ) {
        if (!isBridgeActive(model) || renderContext == null) {
            return;
        }
        FrapiEmitterImpl.emitItemQuads(model, stack, randomSupplier, renderContext);
    }

    /**
     * Flushes dirty {@code ModelDataManager} chunk entries on the client main thread and marks
     * affected block positions dirty on {@code LevelRenderer} so background chunk-meshing worker
     * threads can read updated {@code ModelData} lock-free.
     */
    public static void refreshModelDataOnMainThread(Object clientLevel) {
        if (clientLevel == null || isDedicatedServerEnv()) {
            return;
        }
        FrapiClientModelHelper.refreshModelDataOnMainThread(clientLevel);
    }

    /**
     * Reads cached Forge {@code ModelData} for {@code pos} from {@code clientLevel}'s
     * {@code ModelDataManager} without locking or chunk loading on worker threads.
     */
    public static Object getCachedModelData(Object clientLevel, Object pos) {
        if (pos == null || isDedicatedServerEnv()) {
            return null;
        }
        return FrapiClientModelHelper.getCachedModelData(clientLevel, pos);
    }

    /**
     * Convenience overload resolving the active {@code ClientLevel} from {@code Minecraft.getInstance()}.
     */
    public static Object getCachedModelData(Object pos) {
        return getCachedModelData(null, pos);
    }

    /**
     * Returns the single {@code RenderType} registered for {@code blockState} via Forge's
     * {@code ItemBlockRenderTypes} when exactly one layer is registered, or {@code null} when
     * multi-layer or unavailable.
     */
    public static Object getSingleForgeRenderLayerOrNull(Object blockState) {
        if (blockState == null || isDedicatedServerEnv()) {
            return null;
        }
        return FrapiClientModelHelper.getSingleForgeRenderLayerOrNull(blockState);
    }

    private static boolean isDedicatedServerEnv() {
        try {
            FabricLoader loader = FabricLoader.getInstance();
            if (loader != null) {
                return loader.getEnvironmentType() == EnvType.SERVER;
            }
        } catch (Throwable ignored) {
            // Unit-test environment without initialized FabricLoader
        }
        return false;
    }
}
