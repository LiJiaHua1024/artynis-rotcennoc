package io.github.lijiahua1024.rotcennoc.testmods.localplayer.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import io.github.lijiahua1024.rotcennoc.testmods.localplayer.LocalPlayerProbeState;
import net.minecraft.client.player.LocalPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Mimics supplementaries LocalPlayer mixin: @ModifyExpressionValue at isUsingItem() in aiStep.
 */
@Mixin(LocalPlayer.class)
abstract class LocalPlayerProbeMixin {
    @ModifyExpressionValue(
            method = "aiStep()V",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/player/LocalPlayer;isUsingItem()Z"
            )
    )
    private boolean artynis$usingItem(boolean original) {
        LocalPlayerProbeState.hits++;
        return original;
    }
}
