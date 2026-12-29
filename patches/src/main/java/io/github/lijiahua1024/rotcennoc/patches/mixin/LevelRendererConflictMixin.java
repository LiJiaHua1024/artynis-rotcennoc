package io.github.lijiahua1024.rotcennoc.patches.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import io.github.lijiahua1024.rotcennoc.kernel.KernelConfig;
import io.github.lijiahua1024.rotcennoc.patches.bridge.ClientLevelRenderBridge;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.ParticleEngine;
import net.minecraft.client.renderer.FogRenderer;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.block.BlockRenderDispatcher;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderDispatcher;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.HitResult;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Handwritten stackable patch for LevelRenderer#renderLevel (m_109599_): preserves all vanilla
 * anchors and LVT layout required by fabric-rendering-v1 WorldRendererMixin and third-party mods
 * (including 5-arg ParticleEngine#render, hitResult field ordinal, blockentities constant, and
 * renderDebug) while applying all Forge sky fog, blurMipmap, detached LocalPlayer, entity/BE
 * culling and custom outline, destroyProgress ModelData, drawHighlight, particle frustum, and
 * RenderLevelStageEvent hooks.
 */
@Mixin(LevelRenderer.class)
public abstract class LevelRendererConflictMixin {
    @Shadow
    @Final
    private Minecraft minecraft;

    @Shadow
    private ClientLevel level;

    @Shadow
    private int ticks;

    @Shadow
    protected abstract boolean shouldShowEntityOutlines();

    @Unique
    private boolean artynis$customOutline;

    @Inject(method = "renderLevel", at = @At("HEAD"))
    private void artynis$resetCustomOutline(CallbackInfo ci) {
        this.artynis$customOutline = false;
    }

    @Inject(
            method = "renderLevel",
            at = @At(value = "CONSTANT", args = "stringValue=sky", ordinal = 0)
    )
    private void artynis$setupSkyFogBeforeSky(
            PoseStack poseStack, float partialTick, long finishNanoTime, boolean renderBlockOutline,
            Camera camera, GameRenderer gameRenderer, LightTexture lightTexture, Matrix4f projectionMatrix,
            CallbackInfo ci,
            @Local(index = 21) float renderDistance,
            @Local(index = 22) boolean isFoggy
    ) {
        if (!KernelConfig.isEnabled()) {
            return;
        }
        FogRenderer.setupFog(camera, FogRenderer.FogMode.FOG_SKY, renderDistance, isFoggy, partialTick);
    }

    @Inject(
            method = "renderLevel",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/renderer/LevelRenderer;renderSky(Lcom/mojang/blaze3d/vertex/PoseStack;Lorg/joml/Matrix4f;FLnet/minecraft/client/Camera;ZLjava/lang/Runnable;)V",
                    shift = At.Shift.AFTER
            )
    )
    private void artynis$dispatchAfterSky(
            PoseStack poseStack, float partialTick, long finishNanoTime, boolean renderBlockOutline,
            Camera camera, GameRenderer gameRenderer, LightTexture lightTexture, Matrix4f projectionMatrix,
            CallbackInfo ci,
            @Local Frustum frustum
    ) {
        if (!KernelConfig.isEnabled()) {
            return;
        }
        ClientLevelRenderBridge.dispatchAfterSky(
                (LevelRenderer) (Object) this, poseStack, projectionMatrix, this.ticks, camera, frustum);
    }

    @Inject(
            method = "renderLevel",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/renderer/LevelRenderer;renderChunkLayer(Lnet/minecraft/client/renderer/RenderType;Lcom/mojang/blaze3d/vertex/PoseStack;DDDLorg/joml/Matrix4f;)V",
                    ordinal = 1,
                    shift = At.Shift.BEFORE
            )
    )
    private void artynis$setBlurMipmapBeforeCutoutMipped(CallbackInfo ci) {
        if (!KernelConfig.isEnabled()) {
            return;
        }
        ClientLevelRenderBridge.setBlocksBlurMipmap(this.minecraft);
    }

    @Inject(
            method = "renderLevel",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/renderer/LevelRenderer;renderChunkLayer(Lnet/minecraft/client/renderer/RenderType;Lcom/mojang/blaze3d/vertex/PoseStack;DDDLorg/joml/Matrix4f;)V",
                    ordinal = 1,
                    shift = At.Shift.AFTER
            )
    )
    private void artynis$restoreBlurMipmapAfterCutoutMipped(CallbackInfo ci) {
        if (!KernelConfig.isEnabled()) {
            return;
        }
        ClientLevelRenderBridge.restoreBlocksBlurMipmap(this.minecraft);
    }

    @ModifyExpressionValue(
            method = "renderLevel",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/Camera;getEntity()Lnet/minecraft/world/entity/Entity;",
                    ordinal = 3
            )
    )
    private Entity artynis$allowDetachedLocalPlayer(Entity cameraEntity, @Local Entity entity) {
        if (KernelConfig.isEnabled()
                && entity == this.minecraft.player
                && !this.minecraft.player.isSpectator()) {
            return entity;
        }
        return cameraEntity;
    }

    @Inject(
            method = "renderLevel",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/renderer/LevelRenderer;renderEntity(Lnet/minecraft/world/entity/Entity;DDDFLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;)V"
            )
    )
    private void artynis$checkEntityCustomOutline(CallbackInfo ci, @Local Entity entity) {
        if (!KernelConfig.isEnabled()) {
            return;
        }
        if (this.shouldShowEntityOutlines()
                && !this.minecraft.shouldEntityAppearGlowing(entity)
                && ClientLevelRenderBridge.hasCustomOutlineRendering(entity, this.minecraft.player)) {
            this.artynis$customOutline = true;
        }
    }

    @Inject(
            method = "renderLevel",
            at = @At(value = "CONSTANT", args = "stringValue=blockentities", ordinal = 0)
    )
    private void artynis$dispatchAfterEntities(
            PoseStack poseStack, float partialTick, long finishNanoTime, boolean renderBlockOutline,
            Camera camera, GameRenderer gameRenderer, LightTexture lightTexture, Matrix4f projectionMatrix,
            CallbackInfo ci,
            @Local Frustum frustum
    ) {
        if (!KernelConfig.isEnabled()) {
            return;
        }
        ClientLevelRenderBridge.dispatchAfterEntities(
                (LevelRenderer) (Object) this, poseStack, projectionMatrix, this.ticks, camera, frustum);
    }

    @WrapOperation(
            method = "renderLevel",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/renderer/blockentity/BlockEntityRenderDispatcher;render(Lnet/minecraft/world/level/block/entity/BlockEntity;FLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;)V"
            )
    )
    private void artynis$cullAndOutlineBlockEntity(
            BlockEntityRenderDispatcher dispatcher,
            BlockEntity blockEntity,
            float partialTick,
            PoseStack poseStack,
            MultiBufferSource bufferSource,
            Operation<Void> original,
            @Local Frustum frustum
    ) {
        if (!KernelConfig.isEnabled()) {
            original.call(dispatcher, blockEntity, partialTick, poseStack, bufferSource);
            return;
        }
        if (!frustum.isVisible(ClientLevelRenderBridge.getRenderBoundingBox(blockEntity))) {
            return;
        }
        if (this.shouldShowEntityOutlines()
                && ClientLevelRenderBridge.hasCustomOutlineRendering(blockEntity, this.minecraft.player)) {
            this.artynis$customOutline = true;
        }
        original.call(dispatcher, blockEntity, partialTick, poseStack, bufferSource);
    }

    @ModifyVariable(
            method = "renderLevel",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/renderer/OutlineBufferSource;endOutlineBatch()V",
                    shift = At.Shift.AFTER
            ),
            index = 23
    )
    private boolean artynis$applyCustomOutlineFlag(boolean flag2) {
        return flag2 || (KernelConfig.isEnabled() && this.artynis$customOutline);
    }

    @Inject(
            method = "renderLevel",
            at = @At(value = "CONSTANT", args = "stringValue=destroyProgress", ordinal = 0)
    )
    private void artynis$dispatchAfterBlockEntities(
            PoseStack poseStack, float partialTick, long finishNanoTime, boolean renderBlockOutline,
            Camera camera, GameRenderer gameRenderer, LightTexture lightTexture, Matrix4f projectionMatrix,
            CallbackInfo ci,
            @Local Frustum frustum
    ) {
        if (!KernelConfig.isEnabled()) {
            return;
        }
        ClientLevelRenderBridge.dispatchAfterBlockEntities(
                (LevelRenderer) (Object) this, poseStack, projectionMatrix, this.ticks, camera, frustum);
    }

    @WrapOperation(
            method = "renderLevel",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/renderer/block/BlockRenderDispatcher;renderBreakingTexture(Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/BlockAndTintGetter;Lcom/mojang/blaze3d/vertex/PoseStack;Lcom/mojang/blaze3d/vertex/VertexConsumer;)V"
            )
    )
    private void artynis$renderBreakingWithModelData(
            BlockRenderDispatcher dispatcher,
            BlockState state,
            BlockPos pos,
            BlockAndTintGetter levelView,
            PoseStack poseStack,
            VertexConsumer consumer,
            Operation<Void> original
    ) {
        if (!KernelConfig.isEnabled()) {
            original.call(dispatcher, state, pos, levelView, poseStack, consumer);
            return;
        }
        ClientLevelRenderBridge.renderBreakingTexture(
                dispatcher, state, pos, levelView, poseStack, consumer, this.level);
    }

    @WrapOperation(
            method = "renderLevel",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/level/block/state/BlockState;isAir()Z"
            )
    )
    private boolean artynis$onDrawBlockHighlight(
            BlockState state,
            Operation<Boolean> original,
            @Local(argsOnly = true) PoseStack poseStack,
            @Local(argsOnly = true) float partialTick,
            @Local(argsOnly = true) Camera camera,
            @Local MultiBufferSource.BufferSource bufferSource,
            @Local HitResult hitResult
    ) {
        if (KernelConfig.isEnabled()
                && ClientLevelRenderBridge.onDrawHighlight(
                        (LevelRenderer) (Object) this, camera, hitResult, partialTick, poseStack, bufferSource)) {
            return true;
        }
        return original.call(state);
    }

    @Inject(
            method = "renderLevel",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/renderer/debug/DebugRenderer;render(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource$BufferSource;DDD)V",
                    ordinal = 0
            )
    )
    private void artynis$onDrawEntityHighlight(
            PoseStack poseStack, float partialTick, long finishNanoTime, boolean renderBlockOutline,
            Camera camera, GameRenderer gameRenderer, LightTexture lightTexture, Matrix4f projectionMatrix,
            CallbackInfo ci,
            @Local MultiBufferSource.BufferSource bufferSource,
            @Local HitResult hitResult
    ) {
        if (!KernelConfig.isEnabled()) {
            return;
        }
        if (hitResult != null && hitResult.getType() == HitResult.Type.ENTITY) {
            ClientLevelRenderBridge.onDrawHighlight(
                    (LevelRenderer) (Object) this, camera, hitResult, partialTick, poseStack, bufferSource);
        }
    }

    @WrapOperation(
            method = "renderLevel",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/particle/ParticleEngine;render(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource$BufferSource;Lnet/minecraft/client/renderer/LightTexture;Lnet/minecraft/client/Camera;F)V"
            )
    )
    private void artynis$renderParticlesWithFrustumAndStage(
            ParticleEngine particleEngine,
            PoseStack poseStack,
            MultiBufferSource.BufferSource bufferSource,
            LightTexture lightTexture,
            Camera camera,
            float partialTick,
            Operation<Void> original,
            @Local(argsOnly = true) Matrix4f projectionMatrix,
            @Local Frustum frustum
    ) {
        if (!KernelConfig.isEnabled()) {
            original.call(particleEngine, poseStack, bufferSource, lightTexture, camera, partialTick);
            return;
        }
        ClientLevelRenderBridge.renderParticlesWithFrustum(
                particleEngine, poseStack, bufferSource, lightTexture, camera, partialTick, frustum);
        ClientLevelRenderBridge.dispatchAfterParticles(
                (LevelRenderer) (Object) this, poseStack, projectionMatrix, this.ticks, camera, frustum);
    }

    @Inject(
            method = "renderLevel",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/renderer/LevelRenderer;renderSnowAndRain(Lnet/minecraft/client/renderer/LightTexture;FDDD)V",
                    shift = At.Shift.AFTER
            )
    )
    private void artynis$dispatchAfterWeather(
            PoseStack poseStack, float partialTick, long finishNanoTime, boolean renderBlockOutline,
            Camera camera, GameRenderer gameRenderer, LightTexture lightTexture, Matrix4f projectionMatrix,
            CallbackInfo ci,
            @Local Frustum frustum
    ) {
        if (!KernelConfig.isEnabled()) {
            return;
        }
        ClientLevelRenderBridge.dispatchAfterWeather(
                (LevelRenderer) (Object) this, poseStack, projectionMatrix, this.ticks, camera, frustum);
    }
}
