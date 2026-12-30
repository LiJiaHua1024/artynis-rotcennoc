package io.github.lijiahua1024.rotcennoc.testmods.render.mixin;

import com.mojang.blaze3d.platform.Window;
import com.mojang.blaze3d.vertex.PoseStack;
import io.github.lijiahua1024.rotcennoc.testmods.render.client.RenderProbeState;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.GameRenderer;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.LocalCapture;

/**
 * Mirrors fabric-screen-api-v1 GameRendererMixin BEFORE/AFTER Screen#renderWithTooltip
 * hooks with exact 4-local CAPTURE_FAILEXCEPTION layout.
 */
@Mixin(GameRenderer.class)
public abstract class GameRendererProbeMixin {
    @Inject(
            method = "render",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/gui/screens/Screen;renderWithTooltip(Lnet/minecraft/client/gui/GuiGraphics;IIF)V"
            ),
            locals = LocalCapture.CAPTURE_FAILEXCEPTION
    )
    private void artynis$probeBeforeRenderScreen(
            float tickDelta,
            long startTime,
            boolean tick,
            CallbackInfo ci,
            int mouseX,
            int mouseY,
            Window window,
            Matrix4f projectionMatrix,
            PoseStack modelViewStack,
            GuiGraphics guiGraphics
    ) {
        if (!RenderProbeState.gameRenderProbeActive) {
            return;
        }
        RenderProbeState.gameRenderBeforeCount++;
        RenderProbeState.gameRenderLocalsNonNull = (window != null && projectionMatrix != null && modelViewStack != null && guiGraphics != null);
        RenderProbeState.gameRenderTrace.add("probe_before");
    }

    @Inject(
            method = "render",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/gui/screens/Screen;renderWithTooltip(Lnet/minecraft/client/gui/GuiGraphics;IIF)V",
                    shift = At.Shift.AFTER
            ),
            locals = LocalCapture.CAPTURE_FAILEXCEPTION
    )
    private void artynis$probeAfterRenderScreen(
            float tickDelta,
            long startTime,
            boolean tick,
            CallbackInfo ci,
            int mouseX,
            int mouseY,
            Window window,
            Matrix4f projectionMatrix,
            PoseStack modelViewStack,
            GuiGraphics guiGraphics
    ) {
        if (!RenderProbeState.gameRenderProbeActive) {
            return;
        }
        RenderProbeState.gameRenderAfterCount++;
        if (window == null || projectionMatrix == null || modelViewStack == null || guiGraphics == null) {
            RenderProbeState.gameRenderLocalsNonNull = false;
        }
        RenderProbeState.gameRenderTrace.add("probe_after");
    }
}
