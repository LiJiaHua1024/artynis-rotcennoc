package io.github.lijiahua1024.rotcennoc.testmods.render.mixin;

import io.github.lijiahua1024.rotcennoc.testmods.render.client.RenderProbeState;
import net.minecraft.client.renderer.LevelRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Mirrors key fabric-rendering-v1 WorldRendererMixin anchors inside LevelRenderer#renderLevel:
 * CONSTANT "blockentities", vanilla 5-arg ParticleEngine#render, and renderChunkDebug.
 */
@Mixin(LevelRenderer.class)
public abstract class LevelRendererProbeMixin {
    @Inject(
            method = "renderLevel",
            at = @At(value = "CONSTANT", args = "stringValue=blockentities", ordinal = 0)
    )
    private void artynis$probeBlockEntitiesAnchor(CallbackInfo ci) {
        if (RenderProbeState.levelRenderProbeActive) {
            RenderProbeState.levelBlockEntitiesAnchorHits++;
        }
    }

    @Inject(
            method = "renderLevel",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/particle/ParticleEngine;render(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource$BufferSource;Lnet/minecraft/client/renderer/LightTexture;Lnet/minecraft/client/Camera;F)V"
            )
    )
    private void artynis$probeParticleRenderAnchor(CallbackInfo ci) {
        if (RenderProbeState.levelRenderProbeActive) {
            RenderProbeState.levelParticleAnchorHits++;
        }
    }

    @Inject(
            method = "renderLevel",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/renderer/LevelRenderer;renderDebug(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;Lnet/minecraft/client/Camera;)V"
            )
    )
    private void artynis$probeChunkDebugAnchor(CallbackInfo ci) {
        if (RenderProbeState.levelRenderProbeActive) {
            RenderProbeState.levelChunkDebugAnchorHits++;
        }
    }
}
