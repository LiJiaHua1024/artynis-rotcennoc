package io.github.lijiahua1024.rotcennoc.patches.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import io.github.lijiahua1024.rotcennoc.kernel.KernelConfig;
import io.github.lijiahua1024.rotcennoc.patches.bridge.LevelSetBlockBridge;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Task 23 levelsetblock group (Level#m_6933_ / setBlock) conflict patch:
 * keeps the vanilla setBlock body so lithium's onBlockStateChange LocalCapture @Inject and
 * c2me's isOrAfter @ModifyArg still apply, while adding Forge's immutable pos copy,
 * captureBlockSnapshots path and BlockState.onBlockStateChange hook.
 */
@Mixin(value = Level.class, priority = 1500)
public abstract class LevelSetBlockConflictMixin {
    @Inject(
            method = "setBlock(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;II)Z",
            at = @At("HEAD"),
            cancellable = true
    )
    private void artynis$capturedSetBlock(BlockPos pos, BlockState state, int flags, int maxUpdateDepth,
                                          CallbackInfoReturnable<Boolean> cir) {
        if (!KernelConfig.isEnabled()) {
            return;
        }
        Level self = (Level) (Object) this;
        if (LevelSetBlockBridge.isCapturing(self)) {
            cir.setReturnValue(LevelSetBlockBridge.capturedSetBlock(self, pos, state, flags, maxUpdateDepth));
        }
    }

    @ModifyVariable(
            method = "setBlock(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;II)Z",
            at = @At("HEAD"),
            argsOnly = true,
            ordinal = 0
    )
    private BlockPos artynis$immutablePos(BlockPos pos) {
        if (!KernelConfig.isEnabled()) {
            return pos;
        }
        return pos.immutable();
    }

    @WrapOperation(
            method = "setBlock(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;II)Z",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/level/Level;onBlockStateChange(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/world/level/block/state/BlockState;)V"
            )
    )
    private void artynis$forgeBlockStateChange(Level self, BlockPos pos, BlockState oldState, BlockState newState,
                                               Operation<Void> original) {
        original.call(self, pos, oldState, newState);
        if (!KernelConfig.isEnabled()) {
            return;
        }
        LevelSetBlockBridge.blockStateOnBlockStateChange(newState, self, pos, oldState);
    }
}
