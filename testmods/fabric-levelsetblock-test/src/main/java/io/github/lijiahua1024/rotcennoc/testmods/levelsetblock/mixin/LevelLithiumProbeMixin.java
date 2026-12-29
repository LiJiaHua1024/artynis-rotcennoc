package io.github.lijiahua1024.rotcennoc.testmods.levelsetblock.mixin;

import io.github.lijiahua1024.rotcennoc.testmods.levelsetblock.LevelSetBlockProbeState;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.spongepowered.asm.mixin.injection.callback.LocalCapture;

/**
 * Mimics lithium block/hopper WorldMixin: @Inject at Level.onBlockStateChange in setBlock with
 * LocalCapture.CAPTURE_FAILHARD capturing chunk, block, old and new state.
 */
@Mixin(Level.class)
abstract class LevelLithiumProbeMixin {
    @Inject(
            method = "setBlock(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;II)Z",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/level/Level;onBlockStateChange(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/world/level/block/state/BlockState;)V"
            ),
            locals = LocalCapture.CAPTURE_FAILHARD
    )
    private void artynis$probeBlockChanged(BlockPos pos, BlockState state, int flags, int maxDepth,
                                           CallbackInfoReturnable<Boolean> cir,
                                           LevelChunk chunk, Block block, BlockState oldState, BlockState newState) {
        LevelSetBlockProbeState.lithiumHits++;
        LevelSetBlockProbeState.chunkCaptured = chunk != null;
        LevelSetBlockProbeState.blockCaptured = block != null;
        LevelSetBlockProbeState.oldStatePresent = oldState != null;
        LevelSetBlockProbeState.newStatePresent = newState != null;
    }
}
