package io.github.lijiahua1024.rotcennoc.kernel.bridge;

import com.mojang.blaze3d.vertex.PoseStack;
import net.fabricmc.fabric.api.renderer.v1.Renderer;
import net.fabricmc.fabric.api.renderer.v1.RendererAccess;
import net.fabricmc.fabric.api.renderer.v1.material.BlendMode;
import net.fabricmc.fabric.api.renderer.v1.material.MaterialFinder;
import net.fabricmc.fabric.api.renderer.v1.material.RenderMaterial;
import net.fabricmc.fabric.api.renderer.v1.mesh.QuadEmitter;
import net.fabricmc.fabric.api.renderer.v1.render.RenderContext;
import net.fabricmc.fabric.api.util.TriState;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.BlockEntityWithoutLevelRenderer;
import net.minecraft.client.renderer.ItemBlockRenderTypes;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.client.resources.model.SimpleBakedModel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.state.BlockState;
import org.joml.Matrix4f;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Experimental Task 14 Forge-to-FRAPI (Indium / Indigo) model and render hook bridge.
 * Strictly gated behind -Dartynis.exp.frapiBridge=true / -Dartynis.exp.forgeRenderHooks=true.
 * Contains zero third-party mod IDs or Sodium/Indium internal class references.
 */
public final class ArtynisFrapiBridge {
    private static final Logger LOGGER = LoggerFactory.getLogger("artynis-frapi-bridge");
    private static final Direction[] DIRS = Direction.values();

    private static volatile boolean reflectionInit = false;
    private static volatile Class<?> cModelData;
    private static volatile Object modelDataEmpty;
    private static volatile Method mClientLevelGetModelDataManager;
    private static volatile Field fNeedModelDataRefresh;
    private static volatile Field fModelDataCache;
    private static volatile Method mModelDataManagerGetAtChunk;
    private static volatile Method mModelGetModelData;
    private static volatile Method mModelGetRenderTypes;
    private static volatile Method mModelGetQuads5;
    private static volatile Method mModelUseAo2;
    private static volatile Method mBakedQuadHasAo;
    private static volatile Field fSimpleBakedModelRenderTypes;
    private static volatile Method mItemBlockRenderTypesGetLayers;
    private static volatile Method mClientItemExtOfStack;
    private static volatile Method mClientItemExtGetCustomRenderer;
    private static volatile Method mDispatchRenderStage;
    private static volatile Method mLevelRendererGetFrustum;
    private static volatile Field fLevelRendererTicks;

    private ArtynisFrapiBridge() {}

    public static boolean isEnabled() {
        return Boolean.getBoolean("artynis.exp.frapiBridge");
    }

    public static boolean isRenderHooksEnabled() {
        return Boolean.getBoolean("artynis.exp.forgeRenderHooks");
    }

    private static void ensureInit() {
        if (reflectionInit) return;
        synchronized (ArtynisFrapiBridge.class) {
            if (reflectionInit) return;
            try {
                ClassLoader cl = ArtynisFrapiBridge.class.getClassLoader();
                cModelData = Class.forName("net.minecraftforge.client.model.data.ModelData", false, cl);
                modelDataEmpty = cModelData.getField("EMPTY").get(null);

                Class<?> cMdm = Class.forName("net.minecraftforge.client.model.data.ModelDataManager", false, cl);
                mClientLevelGetModelDataManager = ClientLevel.class.getMethod("getModelDataManager");
                fNeedModelDataRefresh = cMdm.getDeclaredField("needModelDataRefresh");
                fNeedModelDataRefresh.setAccessible(true);
                fModelDataCache = cMdm.getDeclaredField("modelDataCache");
                fModelDataCache.setAccessible(true);
                mModelDataManagerGetAtChunk = cMdm.getMethod("getAt", ChunkPos.class);

                mModelGetModelData = BakedModel.class.getMethod(
                        "getModelData", BlockAndTintGetter.class, BlockPos.class, BlockState.class, cModelData
                );
                mModelGetRenderTypes = BakedModel.class.getMethod(
                        "getRenderTypes", BlockState.class, RandomSource.class, cModelData
                );
                mModelGetQuads5 = BakedModel.class.getMethod(
                        "getQuads", BlockState.class, Direction.class, RandomSource.class, cModelData, RenderType.class
                );
                mModelUseAo2 = BakedModel.class.getMethod("useAmbientOcclusion", BlockState.class, RenderType.class);
                mBakedQuadHasAo = BakedQuad.class.getMethod("hasAmbientOcclusion");

                try {
                    fSimpleBakedModelRenderTypes = SimpleBakedModel.class.getDeclaredField("blockRenderTypes");
                    fSimpleBakedModelRenderTypes.setAccessible(true);
                } catch (NoSuchFieldException ignored) {}

                try {
                    mItemBlockRenderTypesGetLayers = ItemBlockRenderTypes.class.getMethod("getRenderLayers", BlockState.class);
                } catch (NoSuchMethodException ignored) {}

                Class<?> cItemExt = Class.forName("net.minecraftforge.client.extensions.common.IClientItemExtensions", false, cl);
                mClientItemExtOfStack = cItemExt.getMethod("of", ItemStack.class);
                mClientItemExtGetCustomRenderer = cItemExt.getMethod("getCustomRenderer");

                Class<?> cHooks = Class.forName("net.minecraftforge.client.ForgeHooksClient", false, cl);
                mDispatchRenderStage = cHooks.getMethod(
                        "dispatchRenderStage", RenderType.class, LevelRenderer.class, PoseStack.class,
                        Matrix4f.class, int.class, Camera.class, Frustum.class
                );
                mLevelRendererGetFrustum = LevelRenderer.class.getMethod("getFrustum");
                for (Field f : LevelRenderer.class.getDeclaredFields()) {
                    if (f.getType() == int.class && ("ticks".equals(f.getName()) || "field_4073".equals(f.getName()))) {
                        f.setAccessible(true);
                        fLevelRendererTicks = f;
                        break;
                    }
                }
            } catch (Throwable t) {
                LOGGER.error("[ArtynisFrapiBridge] Failed initializing reflection handles", t);
            } finally {
                reflectionInit = true;
            }
        }
    }

    /**
     * Returns false for Forge extended models when the experimental FRAPI bridge is active, routing
     * them through Indium (with Sodium) or Indigo (without Sodium) while keeping plain vanilla models
     * on Sodium's fast path. Never intercepts custom-renderer (BEWLR) item models.
     */
    public static boolean isVanillaAdapter(BakedModel model) {
        if (!isEnabled() || model == null || model.isCustomRenderer()) {
            return true;
        }
        ensureInit();
        if (model instanceof SimpleBakedModel) {
            if (fSimpleBakedModelRenderTypes == null) return true;
            try {
                return fSimpleBakedModelRenderTypes.get(model) == null;
            } catch (Throwable t) {
                return true;
            }
        }
        return false;
    }

    /**
     * Main-thread hook called at end of ClientLevel.tick: flushes all dirty chunks in Forge's
     * ModelDataManager into its thread-safe ConcurrentHashMap modelDataCache and marks affected
     * sections dirty so async chunk-meshing workers (Sodium/Indium) rebuild with up-to-date ModelData.
     */
    @SuppressWarnings("unchecked")
    public static void refreshModelDataOnMainThread(ClientLevel level) {
        if (!isEnabled() || level == null) return;
        ensureInit();
        if (mClientLevelGetModelDataManager == null || fNeedModelDataRefresh == null || mModelDataManagerGetAtChunk == null) {
            return;
        }
        try {
            Object mdm = mClientLevelGetModelDataManager.invoke(level);
            if (mdm == null) return;
            Map<ChunkPos, Set<BlockPos>> needRefresh = (Map<ChunkPos, Set<BlockPos>>) fNeedModelDataRefresh.get(mdm);
            if (needRefresh == null || needRefresh.isEmpty()) return;

            List<ChunkPos> dirtyChunks = new ArrayList<>(needRefresh.keySet());
            List<BlockPos> dirtyPositions = new ArrayList<>();
            for (ChunkPos cp : dirtyChunks) {
                Set<BlockPos> posSet = needRefresh.get(cp);
                if (posSet != null) {
                    synchronized (posSet) {
                        dirtyPositions.addAll(posSet);
                    }
                }
                mModelDataManagerGetAtChunk.invoke(mdm, cp);
            }
            Minecraft mc = Minecraft.getInstance();
            if (mc != null && mc.levelRenderer != null) {
                for (BlockPos p : dirtyPositions) {
                    mc.levelRenderer.setBlocksDirty(p.getX(), p.getY(), p.getZ(), p.getX(), p.getY(), p.getZ());
                }
            }
        } catch (Throwable t) {
            LOGGER.warn("[ArtynisFrapiBridge] refreshModelDataOnMainThread error: {}", t.toString());
        }
    }

    /**
     * Thread-safe lock-free read of cached ModelData for chunk-meshing worker threads.
     * Reads strictly from ModelDataManager.modelDataCache (ConcurrentHashMap) without touching
     * non-thread-safe ClientLevel.getChunk().
     */
    @SuppressWarnings("unchecked")
    private static Object getCachedModelData(BlockPos pos) {
        if (modelDataEmpty == null || mClientLevelGetModelDataManager == null || fModelDataCache == null) {
            return modelDataEmpty;
        }
        try {
            Minecraft mc = Minecraft.getInstance();
            ClientLevel level = mc != null ? mc.level : null;
            if (level == null) return modelDataEmpty;
            Object mdm = mClientLevelGetModelDataManager.invoke(level);
            if (mdm == null) return modelDataEmpty;
            Map<ChunkPos, Map<BlockPos, Object>> cache = (Map<ChunkPos, Map<BlockPos, Object>>) fModelDataCache.get(mdm);
            if (cache == null) return modelDataEmpty;
            Map<BlockPos, Object> chunkMap = cache.get(new ChunkPos(pos));
            if (chunkMap == null) return modelDataEmpty;
            Object data = chunkMap.get(pos);
            return data != null ? data : modelDataEmpty;
        } catch (Throwable t) {
            return modelDataEmpty;
        }
    }

    @SuppressWarnings("unchecked")
    public static void emitBlockQuads(
            BakedModel model,
            BlockAndTintGetter blockView,
            BlockState state,
            BlockPos pos,
            Supplier<RandomSource> randomSupplier,
            RenderContext context
    ) {
        ensureInit();
        Renderer renderer = RendererAccess.INSTANCE.getRenderer();
        if (renderer == null || mModelGetRenderTypes == null || mModelGetQuads5 == null) {
            emitFallbackVanillaQuads(model, state, randomSupplier, context);
            return;
        }
        try {
            Object baseData = getCachedModelData(pos);
            Object modelData = mModelGetModelData != null
                    ? mModelGetModelData.invoke(model, blockView, pos, state, baseData)
                    : baseData;
            if (modelData == null) modelData = modelDataEmpty;

            Iterable<RenderType> renderTypes = (Iterable<RenderType>) mModelGetRenderTypes.invoke(
                    model, state, randomSupplier.get(), modelData
            );
            MaterialFinder finder = renderer.materialFinder();
            QuadEmitter emitter = context.getEmitter();

            for (RenderType rt : renderTypes) {
                boolean modelAo = mModelUseAo2 != null
                        ? (Boolean) mModelUseAo2.invoke(model, state, rt)
                        : model.useAmbientOcclusion();
                BlendMode bm = BlendMode.fromRenderLayer(rt);
                RenderMaterial matAoOn = finder.clear().blendMode(bm).ambientOcclusion(TriState.of(modelAo)).find();
                RenderMaterial matAoOff = modelAo
                        ? finder.clear().blendMode(bm).ambientOcclusion(TriState.FALSE).find()
                        : matAoOn;

                for (Direction dir : DIRS) {
                    if (context.isFaceCulled(dir)) continue;
                    List<BakedQuad> quads = (List<BakedQuad>) mModelGetQuads5.invoke(
                            model, state, dir, randomSupplier.get(), modelData, rt
                    );
                    emitQuadList(emitter, quads, dir, matAoOn, matAoOff);
                }
                List<BakedQuad> unculled = (List<BakedQuad>) mModelGetQuads5.invoke(
                        model, state, null, randomSupplier.get(), modelData, rt
                );
                emitQuadList(emitter, unculled, null, matAoOn, matAoOff);
            }
        } catch (Throwable t) {
            LOGGER.warn("[ArtynisFrapiBridge] emitBlockQuads failed for {}: {}", state, t.toString());
            emitFallbackVanillaQuads(model, state, randomSupplier, context);
        }
    }

    private static void emitQuadList(
            QuadEmitter emitter,
            List<BakedQuad> quads,
            Direction cullFace,
            RenderMaterial matAoOn,
            RenderMaterial matAoOff
    ) {
        if (quads == null || quads.isEmpty()) return;
        for (int i = 0, n = quads.size(); i < n; i++) {
            BakedQuad q = quads.get(i);
            RenderMaterial mat = matAoOn;
            if (matAoOn != matAoOff && mBakedQuadHasAo != null) {
                try {
                    if (!(Boolean) mBakedQuadHasAo.invoke(q)) {
                        mat = matAoOff;
                    }
                } catch (Throwable ignored) {}
            }
            emitter.fromVanilla(q, mat, cullFace);
            emitter.emit();
        }
    }

    private static void emitFallbackVanillaQuads(
            BakedModel model,
            BlockState state,
            Supplier<RandomSource> randomSupplier,
            RenderContext context
    ) {
        Renderer renderer = RendererAccess.INSTANCE.getRenderer();
        RenderMaterial mat = renderer != null ? renderer.materialFinder().find() : null;
        QuadEmitter emitter = context.getEmitter();
        for (Direction dir : DIRS) {
            if (context.isFaceCulled(dir)) continue;
            for (BakedQuad q : model.getQuads(state, dir, randomSupplier.get())) {
                emitter.fromVanilla(q, mat, dir);
                emitter.emit();
            }
        }
        for (BakedQuad q : model.getQuads(state, null, randomSupplier.get())) {
            emitter.fromVanilla(q, mat, null);
            emitter.emit();
        }
    }

    public static void emitItemQuads(
            BakedModel model,
            ItemStack stack,
            Supplier<RandomSource> randomSupplier,
            RenderContext context
    ) {
        emitFallbackVanillaQuads(model, null, randomSupplier, context);
    }

    /**
     * Bridges Forge's ItemBlockRenderTypes.setRenderLayer (stored in BLOCK_RENDER_TYPES) back to
     * vanilla ItemBlockRenderTypes.getChunkRenderType(state) so single-layer API registrations also
     * work on Sodium's fast path without forcing FRAPI.
     */
    @SuppressWarnings("unchecked")
    public static RenderType getSingleForgeRenderLayerOrNull(BlockState state) {
        if (!isEnabled() || state == null) return null;
        ensureInit();
        if (mItemBlockRenderTypesGetLayers == null) return null;
        try {
            Iterable<RenderType> layers = (Iterable<RenderType>) mItemBlockRenderTypesGetLayers.invoke(null, state);
            if (layers == null) return null;
            RenderType first = null;
            int count = 0;
            for (RenderType rt : layers) {
                first = rt;
                count++;
                if (count > 1) return null;
            }
            return count == 1 ? first : null;
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * Invokes Forge's IClientItemExtensions.of(stack).getCustomRenderer().renderByItem(...) when the
     * item defines a custom BEWLR different from Minecraft's default BlockEntityWithoutLevelRenderer.
     */
    public static boolean renderCustomItemIfNotDefault(
            BlockEntityWithoutLevelRenderer vanillaDefault,
            ItemStack stack,
            ItemDisplayContext displayContext,
            PoseStack poseStack,
            MultiBufferSource buffer,
            int packedLight,
            int packedOverlay
    ) {
        if (!isRenderHooksEnabled()) return false;
        ensureInit();
        if (mClientItemExtOfStack == null || mClientItemExtGetCustomRenderer == null) return false;
        try {
            Object ext = mClientItemExtOfStack.invoke(null, stack);
            if (ext == null) return false;
            BlockEntityWithoutLevelRenderer custom = (BlockEntityWithoutLevelRenderer) mClientItemExtGetCustomRenderer.invoke(ext);
            if (custom != null && custom != vanillaDefault) {
                custom.renderByItem(stack, displayContext, poseStack, buffer, packedLight, packedOverlay);
                return true;
            }
        } catch (Throwable t) {
            LOGGER.warn("[ArtynisFrapiBridge] renderCustomItemIfNotDefault error: {}", t.toString());
        }
        return false;
    }

    /**
     * Re-dispatches Forge's RenderLevelStageEvent for chunk layers after Sodium's @Overwrite of
     * LevelRenderer#renderChunkLayer.
     */
    public static void dispatchRenderChunkLayerStage(
            RenderType renderType,
            LevelRenderer levelRenderer,
            PoseStack poseStack,
            Matrix4f projectionMatrix
    ) {
        if (!isRenderHooksEnabled()) return;
        ensureInit();
        if (mDispatchRenderStage == null) return;
        try {
            Minecraft mc = Minecraft.getInstance();
            if (mc == null || mc.gameRenderer == null) return;
            Camera camera = mc.gameRenderer.getMainCamera();
            Frustum frustum = mLevelRendererGetFrustum != null
                    ? (Frustum) mLevelRendererGetFrustum.invoke(levelRenderer)
                    : null;
            int ticks = fLevelRendererTicks != null ? fLevelRendererTicks.getInt(levelRenderer) : 0;
            mDispatchRenderStage.invoke(
                    null, renderType, levelRenderer, poseStack, projectionMatrix, ticks, camera, frustum
            );
        } catch (Throwable t) {
            LOGGER.warn("[ArtynisFrapiBridge] dispatchRenderChunkLayerStage error: {}", t.toString());
        }
    }
}
