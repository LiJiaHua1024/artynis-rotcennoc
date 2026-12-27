package io.github.lijiahua1024.rotcennoc.patches.mixin;

import net.minecraft.client.renderer.ScreenEffectRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.state.BlockState;
import org.apache.commons.lang3.tuple.Pair;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Companion patch for D8 conflict method ScreenEffectRenderer#renderScreenEffect (kept vanilla
 * in conflicts.json so Fabric mixins targeting renderScreenEffect apply cleanly):
 * Vanilla renderScreenEffect invokes getViewBlockingState(Player) on every rendered frame.
 * Forge replaced getViewBlockingState(Player) with getOverlayBlock(player).getLeft() without a
 * null guard because Forge's own renderScreenEffect calls getOverlayBlock(player) directly.
 * Guarding null here preserves vanilla renderScreenEffect and Forge getOverlayBlock without a
 * frame-1 NullPointerException when the player head is not inside an opaque block.
 */
@Mixin(ScreenEffectRenderer.class)
public abstract class ScreenEffectRendererMixin {
    @Shadow(remap = false)
    private static Pair<BlockState, BlockPos> getOverlayBlock(Player player) {
        throw new AssertionError();
    }

    @Inject(method = "getViewBlockingState", at = @At("HEAD"), cancellable = true)
    private static void artynis$nullSafeGetViewBlockingState(Player player, CallbackInfoReturnable<BlockState> cir) {
        Pair<BlockState, BlockPos> overlay = getOverlayBlock(player);
        cir.setReturnValue(overlay != null ? overlay.getLeft() : null);
    }
}
