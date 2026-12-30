package io.github.lijiahua1024.rotcennoc.testmods.render.mixin;

import io.github.lijiahua1024.rotcennoc.testmods.render.client.RenderProbeState;
import net.minecraft.client.renderer.block.LiquidBlockRenderer;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/**
 * Mirrors fabric-rendering-fluids-v1 FluidRendererMixin anchors in LiquidBlockRenderer#tesselate:
 * sprite array ModifyVariable at isSameFluid and tint ModifyVariable at CONSTANT intValue=16.
 */
@Mixin(value = LiquidBlockRenderer.class, priority = 500)
public abstract class LiquidBlockRendererProbeMixin {
    @ModifyVariable(
            method = "tesselate",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/renderer/block/LiquidBlockRenderer;isNeighborSameFluid(Lnet/minecraft/world/level/material/FluidState;Lnet/minecraft/world/level/material/FluidState;)Z"
            ),
            ordinal = 0
    )
    private TextureAtlasSprite[] artynis$probeSpritesAnchor(TextureAtlasSprite[] sprites) {
        if (Thread.currentThread() == RenderProbeState.liquidProbeThread) {
            RenderProbeState.liquidSameFluidAnchorHits++;
        }
        return sprites;
    }

    @ModifyVariable(
            method = "tesselate",
            at = @At(
                    value = "CONSTANT",
                    args = "intValue=16",
                    ordinal = 0,
                    shift = At.Shift.BEFORE
            ),
            ordinal = 0
    )
    private int artynis$probeTintAnchor(int tint) {
        if (Thread.currentThread() == RenderProbeState.liquidProbeThread) {
            RenderProbeState.liquidTintConstAnchorHits++;
        }
        return tint;
    }
}
