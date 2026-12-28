package io.github.lijiahua1024.rotcennoc.patches.mixin;

import com.mojang.datafixers.util.Either;
import io.github.lijiahua1024.rotcennoc.kernel.KernelConfig;
import io.github.lijiahua1024.rotcennoc.patches.bridge.ForgeRuntimeBridge;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Unit;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Optional;

/**
 * Group 4 (ServerPlayer#m_7720_ / startSleepInBed) sleeping-time bridge (priority 900):
 * Injects strictly around {@code Level.isDay()} (far after Fabric's {@code CAPTURE_FAILHARD} at
 * {@code BlockState.getValue}) before Fabric's priority-1000 {@code @Redirect redirectDaySleepCheck}
 * replaces the {@code isDay()} invoke, bridging Forge's {@code SleepingTimeCheckEvent} into
 * Fabric's {@code EntitySleepEvents.ALLOW_SLEEP_TIME} without redirect collision.
 */
@Mixin(value = ServerPlayer.class, priority = 900)
public abstract class ServerPlayerSleepTimeConflictMixin {
    @Inject(
            method = "startSleepInBed(Lnet/minecraft/core/BlockPos;)Lcom/mojang/datafixers/util/Either;",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/Level;isDay()Z")
    )
    private void artynis$pushSleepingTimeCheck(
            BlockPos pos, CallbackInfoReturnable<Either<Player.BedSleepingProblem, Unit>> cir) {
        if (!KernelConfig.isEnabled()) {
            return;
        }
        ForgeRuntimeBridge.pushSleepingTimeCheck((ServerPlayer) (Object) this, Optional.of(pos));
    }

    @Inject(
            method = "startSleepInBed(Lnet/minecraft/core/BlockPos;)Lcom/mojang/datafixers/util/Either;",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/Level;isDay()Z", shift = At.Shift.AFTER)
    )
    private void artynis$clearSleepingTimeCheckAfter(
            BlockPos pos, CallbackInfoReturnable<Either<Player.BedSleepingProblem, Unit>> cir) {
        ForgeRuntimeBridge.clearSleepingTimeCheck();
    }

    @Inject(
            method = "startSleepInBed(Lnet/minecraft/core/BlockPos;)Lcom/mojang/datafixers/util/Either;",
            at = @At("RETURN")
    )
    private void artynis$clearSleepingTimeCheckReturn(
            BlockPos pos, CallbackInfoReturnable<Either<Player.BedSleepingProblem, Unit>> cir) {
        ForgeRuntimeBridge.clearSleepingTimeCheck();
    }
}
