package io.github.lijiahua1024.rotcennoc.testmods.levelrenderer.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import io.github.lijiahua1024.rotcennoc.testmods.levelrenderer.LevelRendererProbeState;
import net.minecraft.client.renderer.LevelRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Mimics supplementaries LevelRenderer mixin: @ModifyExpressionValue at BlockState.getLightEmission() in getLightColor.
 */
@Mixin(LevelRenderer.class)
abstract class LevelRendererProbeMixin {
    @ModifyExpressionValue(
            method = "getLightColor(Lnet/minecraft/world/level/BlockAndTintGetter;Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/core/BlockPos;)I",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/level/block/state/BlockState;getLightEmission()I"
            )
    )
    private static int artynis$lightEmission(int original) {
        LevelRendererProbeState.hits++;
        return 7;
    }
}
