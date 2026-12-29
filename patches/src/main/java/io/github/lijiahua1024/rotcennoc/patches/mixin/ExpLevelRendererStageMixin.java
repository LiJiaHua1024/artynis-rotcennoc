package io.github.lijiahua1024.rotcennoc.patches.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import io.github.lijiahua1024.rotcennoc.kernel.bridge.ArtynisFrapiBridge;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.RenderType;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Experimental Task 14 probe: tests whether a high-priority (1500) @Inject(TAIL) on
 * LevelRenderer#renderChunkLayer successfully stacks after Sodium's @Overwrite to restore
 * Forge's 5 terrain RenderLevelStageEvent dispatches without referencing any Sodium classes.
 */
@Mixin(value = LevelRenderer.class, priority = 1500)
public abstract class ExpLevelRendererStageMixin {
    @Inject(method = "renderChunkLayer", at = @At("TAIL"))
    private void artynis$expDispatchRenderChunkLayerStage(
            RenderType renderType,
            PoseStack poseStack,
            double camX,
            double camY,
            double camZ,
            Matrix4f projectionMatrix,
            CallbackInfo ci
    ) {
        ArtynisFrapiBridge.dispatchRenderChunkLayerStage(
                renderType, (LevelRenderer) (Object) this, poseStack, projectionMatrix
        );
    }
}
