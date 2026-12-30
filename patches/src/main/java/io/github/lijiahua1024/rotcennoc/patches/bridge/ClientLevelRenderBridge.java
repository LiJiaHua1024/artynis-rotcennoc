package io.github.lijiahua1024.rotcennoc.patches.bridge;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.ParticleEngine;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.block.BlockRenderDispatcher;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import org.joml.Matrix4f;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

/**
 * Client-only bridge for LevelRenderer#renderLevel (m_109599_) Forge hooks.
 */
public final class ClientLevelRenderBridge {
    private static volatile MethodHandle setBlurMipmap;
    private static volatile MethodHandle restoreLastBlurMipmap;
    private static volatile MethodHandle entityCustomOutline;
    private static volatile MethodHandle beRenderBoundingBox;
    private static volatile MethodHandle beCustomOutline;
    private static volatile MethodHandle levelGetModelDataManager;
    private static volatile MethodHandle modelDataManagerGetAt;
    private static volatile Object emptyModelData;
    private static volatile MethodHandle renderBreakingTextureForge;
    private static volatile MethodHandle onDrawHighlight;
    private static volatile MethodHandle renderParticlesForge;
    private static volatile MethodHandle dispatchRenderStage;
    private static volatile Object stageAfterSky;
    private static volatile Object stageAfterEntities;
    private static volatile Object stageAfterBlockEntities;
    private static volatile Object stageAfterParticles;
    private static volatile Object stageAfterWeather;

    private ClientLevelRenderBridge() {}

    private static RuntimeException unwrap(Throwable t) {
        if (t instanceof RuntimeException re) {
            return re;
        }
        if (t instanceof Error err) {
            throw err;
        }
        return new IllegalStateException("Client level-render bridge invocation failed", t);
    }

    public static void setBlocksBlurMipmap(Minecraft mc) {
        try {
            MethodHandle mh = setBlurMipmap;
            if (mh == null) {
                mh = MethodHandles.publicLookup().findVirtual(
                        AbstractTexture.class, "setBlurMipmap",
                        MethodType.methodType(void.class, boolean.class, boolean.class));
                setBlurMipmap = mh;
            }
            AbstractTexture atlas = mc.getModelManager().getAtlas(TextureAtlas.LOCATION_BLOCKS);
            mh.invokeExact(atlas, false, mc.options.mipmapLevels().get() > 0);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    public static void restoreBlocksBlurMipmap(Minecraft mc) {
        try {
            MethodHandle mh = restoreLastBlurMipmap;
            if (mh == null) {
                mh = MethodHandles.publicLookup().findVirtual(
                        AbstractTexture.class, "restoreLastBlurMipmap",
                        MethodType.methodType(void.class));
                restoreLastBlurMipmap = mh;
            }
            AbstractTexture atlas = mc.getModelManager().getAtlas(TextureAtlas.LOCATION_BLOCKS);
            mh.invokeExact(atlas);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    public static boolean hasCustomOutlineRendering(Entity entity, Player player) {
        try {
            MethodHandle mh = entityCustomOutline;
            if (mh == null) {
                mh = MethodHandles.publicLookup().findVirtual(
                        Entity.class, "hasCustomOutlineRendering",
                        MethodType.methodType(boolean.class, Player.class));
                entityCustomOutline = mh;
            }
            return (boolean) mh.invokeExact(entity, player);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    public static AABB getRenderBoundingBox(BlockEntity blockEntity) {
        try {
            MethodHandle mh = beRenderBoundingBox;
            if (mh == null) {
                mh = MethodHandles.publicLookup().findVirtual(
                        BlockEntity.class, "getRenderBoundingBox",
                        MethodType.methodType(AABB.class));
                beRenderBoundingBox = mh;
            }
            return (AABB) mh.invokeExact(blockEntity);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    public static boolean hasCustomOutlineRendering(BlockEntity blockEntity, Player player) {
        try {
            MethodHandle mh = beCustomOutline;
            if (mh == null) {
                mh = MethodHandles.publicLookup().findVirtual(
                        BlockEntity.class, "hasCustomOutlineRendering",
                        MethodType.methodType(boolean.class, Player.class));
                beCustomOutline = mh;
            }
            return (boolean) mh.invokeExact(blockEntity, player);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    public static void renderBreakingTexture(
            BlockRenderDispatcher dispatcher,
            BlockState state,
            BlockPos pos,
            BlockAndTintGetter levelView,
            PoseStack poseStack,
            VertexConsumer consumer,
            ClientLevel clientLevel
    ) {
        try {
            MethodHandle getMgr = levelGetModelDataManager;
            MethodHandle getAt = modelDataManagerGetAt;
            MethodHandle renderMh = renderBreakingTextureForge;
            Object empty = emptyModelData;
            if (renderMh == null || getMgr == null || getAt == null || empty == null) {
                Class<?> mgrCls = Class.forName("net.minecraftforge.client.model.data.ModelDataManager");
                Class<?> mdCls = Class.forName("net.minecraftforge.client.model.data.ModelData");
                MethodHandles.Lookup lookup = MethodHandles.publicLookup();
                getMgr = lookup.findVirtual(ClientLevel.class, "getModelDataManager", MethodType.methodType(mgrCls))
                        .asType(MethodType.methodType(Object.class, ClientLevel.class));
                getAt = lookup.findVirtual(mgrCls, "getAt", MethodType.methodType(mdCls, BlockPos.class))
                        .asType(MethodType.methodType(Object.class, Object.class, BlockPos.class));
                empty = mdCls.getField("EMPTY").get(null);
                renderMh = lookup.findVirtual(
                                BlockRenderDispatcher.class,
                                "renderBreakingTexture",
                                MethodType.methodType(void.class, BlockState.class, BlockPos.class,
                                        BlockAndTintGetter.class, PoseStack.class, VertexConsumer.class, mdCls))
                        .asType(MethodType.methodType(void.class, BlockRenderDispatcher.class, BlockState.class,
                                BlockPos.class, BlockAndTintGetter.class, PoseStack.class, VertexConsumer.class, Object.class));
                levelGetModelDataManager = getMgr;
                modelDataManagerGetAt = getAt;
                emptyModelData = empty;
                renderBreakingTextureForge = renderMh;
            }
            Object mgr = getMgr.invokeExact(clientLevel);
            Object md = mgr != null ? getAt.invokeExact(mgr, pos) : null;
            renderMh.invokeExact(dispatcher, state, pos, levelView, poseStack, consumer, md != null ? md : empty);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    public static boolean onDrawHighlight(
            LevelRenderer levelRenderer,
            Camera camera,
            HitResult target,
            float partialTick,
            PoseStack poseStack,
            MultiBufferSource bufferSource
    ) {
        try {
            MethodHandle mh = onDrawHighlight;
            if (mh == null) {
                Class<?> hooksCls = Class.forName("net.minecraftforge.client.ForgeHooksClient");
                mh = MethodHandles.publicLookup().findStatic(
                        hooksCls, "onDrawHighlight",
                        MethodType.methodType(boolean.class, LevelRenderer.class, Camera.class,
                                HitResult.class, float.class, PoseStack.class, MultiBufferSource.class));
                onDrawHighlight = mh;
            }
            return (boolean) mh.invokeExact(levelRenderer, camera, target, partialTick, poseStack, bufferSource);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    public static void renderParticlesWithFrustum(
            ParticleEngine particleEngine,
            PoseStack poseStack,
            MultiBufferSource.BufferSource bufferSource,
            LightTexture lightTexture,
            Camera camera,
            float partialTick,
            Frustum frustum
    ) {
        try {
            MethodHandle mh = renderParticlesForge;
            if (mh == null) {
                mh = MethodHandles.publicLookup().findVirtual(
                        ParticleEngine.class, "render",
                        MethodType.methodType(void.class, PoseStack.class, MultiBufferSource.BufferSource.class,
                                LightTexture.class, Camera.class, float.class, Frustum.class));
                renderParticlesForge = mh;
            }
            mh.invokeExact(particleEngine, poseStack, bufferSource, lightTexture, camera, partialTick, frustum);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    private static void ensureStages() throws Throwable {
        if (dispatchRenderStage != null) {
            return;
        }
        Class<?> stageCls = Class.forName("net.minecraftforge.client.event.RenderLevelStageEvent$Stage");
        Class<?> hooksCls = Class.forName("net.minecraftforge.client.ForgeHooksClient");
        stageAfterSky = stageCls.getField("AFTER_SKY").get(null);
        stageAfterEntities = stageCls.getField("AFTER_ENTITIES").get(null);
        stageAfterBlockEntities = stageCls.getField("AFTER_BLOCK_ENTITIES").get(null);
        stageAfterParticles = stageCls.getField("AFTER_PARTICLES").get(null);
        stageAfterWeather = stageCls.getField("AFTER_WEATHER").get(null);
        dispatchRenderStage = MethodHandles.publicLookup().findStatic(
                        hooksCls, "dispatchRenderStage",
                        MethodType.methodType(void.class, stageCls, LevelRenderer.class, PoseStack.class,
                                Matrix4f.class, int.class, Camera.class, Frustum.class))
                .asType(MethodType.methodType(void.class, Object.class, LevelRenderer.class, PoseStack.class,
                        Matrix4f.class, int.class, Camera.class, Frustum.class));
    }

    private static void dispatchStage(
            Object stage,
            LevelRenderer levelRenderer,
            PoseStack poseStack,
            Matrix4f projectionMatrix,
            int ticks,
            Camera camera,
            Frustum frustum
    ) {
        try {
            dispatchRenderStage.invokeExact(stage, levelRenderer, poseStack, projectionMatrix, ticks, camera, frustum);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    public static void dispatchAfterSky(
            LevelRenderer lr, PoseStack ps, Matrix4f proj, int ticks, Camera cam, Frustum frustum) {
        try {
            ensureStages();
            dispatchStage(stageAfterSky, lr, ps, proj, ticks, cam, frustum);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    public static void dispatchAfterEntities(
            LevelRenderer lr, PoseStack ps, Matrix4f proj, int ticks, Camera cam, Frustum frustum) {
        try {
            ensureStages();
            dispatchStage(stageAfterEntities, lr, ps, proj, ticks, cam, frustum);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    public static void dispatchAfterBlockEntities(
            LevelRenderer lr, PoseStack ps, Matrix4f proj, int ticks, Camera cam, Frustum frustum) {
        try {
            ensureStages();
            dispatchStage(stageAfterBlockEntities, lr, ps, proj, ticks, cam, frustum);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    public static void dispatchAfterParticles(
            LevelRenderer lr, PoseStack ps, Matrix4f proj, int ticks, Camera cam, Frustum frustum) {
        try {
            ensureStages();
            dispatchStage(stageAfterParticles, lr, ps, proj, ticks, cam, frustum);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    public static void dispatchAfterWeather(
            LevelRenderer lr, PoseStack ps, Matrix4f proj, int ticks, Camera cam, Frustum frustum) {
        try {
            ensureStages();
            dispatchStage(stageAfterWeather, lr, ps, proj, ticks, cam, frustum);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }
}
