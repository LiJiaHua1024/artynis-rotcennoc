package io.github.lijiahua1024.rotcennoc.patches.mixin;

import io.github.lijiahua1024.rotcennoc.kernel.KernelConfig;
import io.github.lijiahua1024.rotcennoc.patches.bridge.ForgeRuntimeBridge;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Group 4 (LivingEntity#m_21259_ / getBedOrientation &amp; LivingEntity#m_5802_ / startSleeping)
 * conflict patch:
 * Preserves Fabric {@code fabric-entity-events-v1}'s {@code LivingEntityMixin} hooks
 * ({@code MODIFY_SLEEPING_DIRECTION}, {@code ALLOW_BED}, {@code SET_BED_OCCUPATION_STATE},
 * {@code START_SLEEPING}) while restoring Forge's {@code Direction.UP} fallback and
 * {@code IForgeBlockState#isBed}/{@code getBedDirection}/{@code setBedOccupied} hooks.
 */
@Mixin(value = LivingEntity.class, priority = 1500)
public abstract class LivingEntityConflictMixin {
    @Inject(
            method = "getBedOrientation()Lnet/minecraft/core/Direction;",
            at = @At("RETURN"),
            cancellable = true
    )
    private void artynis$getForgeBedOrientation(CallbackInfoReturnable<Direction> cir) {
        if (!KernelConfig.isEnabled()) {
            return;
        }
        LivingEntity self = (LivingEntity) (Object) this;
        BlockPos blockpos = self.getSleepingPos().orElse(null);
        if (blockpos == null) {
            cir.setReturnValue(Direction.UP);
            return;
        }
        if (cir.getReturnValue() != null) {
            return;
        }
        BlockState state = self.level().getBlockState(blockpos);
        cir.setReturnValue(!ForgeRuntimeBridge.isBed(state, self.level(), blockpos, self)
                ? Direction.UP
                : ForgeRuntimeBridge.getBedDirection(state, self.level(), blockpos));
    }

    @Inject(
            method = "startSleeping(Lnet/minecraft/core/BlockPos;)V",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/entity/LivingEntity;setPose(Lnet/minecraft/world/entity/Pose;)V"
            )
    )
    private void artynis$setForgeBedOccupied(BlockPos pos, CallbackInfo ci) {
        if (!KernelConfig.isEnabled()) {
            return;
        }
        LivingEntity self = (LivingEntity) (Object) this;
        BlockState state = self.level().getBlockState(pos);
        if (!(state.getBlock() instanceof BedBlock)
                && ForgeRuntimeBridge.isBed(state, self.level(), pos, self)) {
            ForgeRuntimeBridge.setBedOccupied(state, self.level(), pos, self, true);
        }
    }

    @Inject(
            method = "stopSleeping()V",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/entity/LivingEntity;clearSleepingPos()V"
            )
    )
    private void artynis$clearForgeBedOccupied(CallbackInfo ci) {
        if (!KernelConfig.isEnabled()) {
            return;
        }
        LivingEntity self = (LivingEntity) (Object) this;
        self.getSleepingPos().filter(self.level()::hasChunkAt).ifPresent(pos -> {
            BlockState state = self.level().getBlockState(pos);
            if (!(state.getBlock() instanceof BedBlock)
                    && ForgeRuntimeBridge.isBed(state, self.level(), pos, self)) {
                ForgeRuntimeBridge.setBedOccupied(state, self.level(), pos, self, false);
            }
        });
    }
}
