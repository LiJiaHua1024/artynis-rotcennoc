package io.github.lijiahua1024.rotcennoc.kernel.bridge;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.ItemBlockRenderTypes;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.state.BlockState;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Package-private client-side reflection helper for Forge's {@code IForgeBakedModel},
 * {@code ModelDataManager}, {@code BakedQuad#hasAmbientOcclusion}, and {@code ItemBlockRenderTypes}.
 */
final class FrapiClientModelHelper {

    private static volatile boolean initialized = false;
    static volatile Object modelDataEmpty;
    private static volatile Method mClientLevelGetModelDataManager;
    private static volatile Field fNeedModelDataRefresh;
    private static volatile Field fModelDataCache;
    private static volatile Method mModelDataManagerGetAtChunk;
    private static volatile Method mModelDataManagerGetAtPos;
    static volatile Method mModelGetModelData;
    static volatile Method mModelGetRenderTypes;
    static volatile Method mModelGetQuads5;
    static volatile Method mModelUseAo2;
    static volatile Method mModelGetRenderPasses;
    static volatile Method mModelGetItemRenderTypes;
    static volatile Method mBakedQuadHasAo;
    private static volatile Method mItemBlockRenderTypesGetLayers;

    private FrapiClientModelHelper() {}

    static RuntimeException propagateReflectiveFailure(String context, Throwable t) {
        Throwable actual = (t instanceof InvocationTargetException ite && ite.getTargetException() != null)
                ? ite.getTargetException()
                : t;
        if (actual instanceof RuntimeException re) {
            throw re;
        }
        if (actual instanceof Error err) {
            throw err;
        }
        throw new IllegalStateException(context, actual);
    }

    static void ensureInit() {
        if (initialized) {
            return;
        }
        synchronized (FrapiClientModelHelper.class) {
            if (initialized) {
                return;
            }
            try {
                ClassLoader cl = FrapiClientModelHelper.class.getClassLoader();
                Class<?> cModelData = Class.forName("net.minecraftforge.client.model.data.ModelData", false, cl);
                modelDataEmpty = cModelData.getField("EMPTY").get(null);

                Class<?> cMdm = Class.forName("net.minecraftforge.client.model.data.ModelDataManager", false, cl);
                mClientLevelGetModelDataManager = ClientLevel.class.getMethod("getModelDataManager");
                fNeedModelDataRefresh = cMdm.getDeclaredField("needModelDataRefresh");
                fNeedModelDataRefresh.setAccessible(true);
                fModelDataCache = cMdm.getDeclaredField("modelDataCache");
                fModelDataCache.setAccessible(true);
                mModelDataManagerGetAtChunk = cMdm.getMethod("getAt", ChunkPos.class);
                mModelDataManagerGetAtPos = cMdm.getMethod("getAt", BlockPos.class);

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
                mModelGetRenderPasses = BakedModel.class.getMethod("getRenderPasses", ItemStack.class, boolean.class);
                mModelGetItemRenderTypes = BakedModel.class.getMethod("getRenderTypes", ItemStack.class, boolean.class);
                mBakedQuadHasAo = BakedQuad.class.getMethod("hasAmbientOcclusion");
                try {
                    mItemBlockRenderTypesGetLayers = ItemBlockRenderTypes.class.getMethod("getRenderLayers", BlockState.class);
                } catch (NoSuchMethodException absent) {
                    // Optional: getSingleForgeRenderLayerOrNull answers null without it.
                    mItemBlockRenderTypesGetLayers = null;
                }
                initialized = true;
            } catch (Throwable t) {
                throw propagateReflectiveFailure("[ArtynisFrapiBridge] Client Forge model reflection init failed", t);
            }
        }
    }

    @SuppressWarnings("unchecked")
    static void refreshModelDataOnMainThread(Object levelObj) {
        if (!(levelObj instanceof ClientLevel level)) {
            return;
        }
        ensureInit();
        if (mClientLevelGetModelDataManager == null || fNeedModelDataRefresh == null || mModelDataManagerGetAtChunk == null) {
            throw new IllegalStateException("[ArtynisFrapiBridge] ModelDataManager reflection handles uninitialized");
        }
        try {
            Object mdm = mClientLevelGetModelDataManager.invoke(level);
            if (mdm == null) {
                return;
            }
            Map<ChunkPos, Set<BlockPos>> needRefresh = (Map<ChunkPos, Set<BlockPos>>) fNeedModelDataRefresh.get(mdm);
            if (needRefresh == null || needRefresh.isEmpty()) {
                return;
            }
            List<ChunkPos> dirtyChunks = new ArrayList<>(needRefresh.keySet());
            Set<BlockPos> dirtyPositions = new LinkedHashSet<>();
            for (ChunkPos cp : dirtyChunks) {
                Set<BlockPos> posSet = needRefresh.get(cp);
                if (posSet != null) {
                    synchronized (posSet) {
                        dirtyPositions.addAll(posSet);
                    }
                }
                mModelDataManagerGetAtChunk.invoke(mdm, cp);
                if (posSet != null) {
                    synchronized (posSet) {
                        dirtyPositions.addAll(posSet);
                    }
                }
            }
            Minecraft mc = Minecraft.getInstance();
            if (mc != null && mc.levelRenderer != null) {
                for (BlockPos p : dirtyPositions) {
                    mc.levelRenderer.setBlocksDirty(p.getX(), p.getY(), p.getZ(), p.getX(), p.getY(), p.getZ());
                }
            }
        } catch (Throwable t) {
            throw propagateReflectiveFailure("[ArtynisFrapiBridge] refreshModelDataOnMainThread failed", t);
        }
    }

    @SuppressWarnings("unchecked")
    static Object getCachedModelData(Object levelObj, Object posObj) {
        ensureInit();
        if (!(posObj instanceof BlockPos pos)) {
            return modelDataEmpty;
        }
        if (mClientLevelGetModelDataManager == null || fModelDataCache == null) {
            throw new IllegalStateException("[ArtynisFrapiBridge] ModelDataManager cache handles uninitialized");
        }
        try {
            Minecraft mc = Minecraft.getInstance();
            ClientLevel level = (levelObj instanceof ClientLevel cl) ? cl : (mc != null ? mc.level : null);
            if (level == null) {
                return modelDataEmpty;
            }
            Object mdm = mClientLevelGetModelDataManager.invoke(level);
            if (mdm == null) {
                return modelDataEmpty;
            }
            Map<ChunkPos, Map<BlockPos, Object>> cache = (Map<ChunkPos, Map<BlockPos, Object>>) fModelDataCache.get(mdm);
            if (cache != null) {
                Map<BlockPos, Object> chunkMap = cache.get(new ChunkPos(pos));
                if (chunkMap != null) {
                    Object data = chunkMap.get(pos);
                    if (data != null) {
                        return data;
                    }
                }
            }
            if (mc != null && mc.isSameThread() && mModelDataManagerGetAtPos != null) {
                Object live = mModelDataManagerGetAtPos.invoke(mdm, pos);
                if (live != null) {
                    return live;
                }
            }
            return modelDataEmpty;
        } catch (Throwable t) {
            throw propagateReflectiveFailure("[ArtynisFrapiBridge] getCachedModelData failed", t);
        }
    }

    @SuppressWarnings("unchecked")
    static RenderType getSingleForgeRenderLayerOrNull(Object stateObj) {
        if (!(stateObj instanceof BlockState state)) {
            return null;
        }
        ensureInit();
        if (mItemBlockRenderTypesGetLayers == null) {
            throw new IllegalStateException("[ArtynisFrapiBridge] ItemBlockRenderTypes#getRenderLayers handle uninitialized");
        }
        try {
            Iterable<RenderType> layers = (Iterable<RenderType>) mItemBlockRenderTypesGetLayers.invoke(null, state);
            if (layers == null) {
                return null;
            }
            RenderType first = null;
            int count = 0;
            for (RenderType rt : layers) {
                first = rt;
                count++;
                if (count > 1) {
                    return null;
                }
            }
            return count == 1 ? first : null;
        } catch (Throwable t) {
            throw propagateReflectiveFailure("[ArtynisFrapiBridge] getSingleForgeRenderLayerOrNull failed", t);
        }
    }

    @SuppressWarnings("unchecked")
    static List<BakedQuad> getQuads5Or3(
            BakedModel model,
            BlockState state,
            Direction side,
            RandomSource rand,
            Object modelData,
            RenderType renderType
    ) {
        try {
            if (mModelGetQuads5 != null && modelData != null) {
                List<BakedQuad> quads = (List<BakedQuad>) mModelGetQuads5.invoke(model, state, side, rand, modelData, renderType);
                return quads != null ? quads : Collections.emptyList();
            }
            List<BakedQuad> quads = model.getQuads(state, side, rand);
            return quads != null ? quads : Collections.emptyList();
        } catch (Throwable t) {
            throw propagateReflectiveFailure("[ArtynisFrapiBridge] BakedModel#getQuads failed", t);
        }
    }
}
