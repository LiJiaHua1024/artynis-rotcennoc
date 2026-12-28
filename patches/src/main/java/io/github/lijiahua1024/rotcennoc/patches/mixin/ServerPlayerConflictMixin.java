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
 * Group 4 (ServerPlayer#m_7720_ / startSleepInBed) HEAD conflict patch (priority 1500):
 * Runs AFTER Fabric {@code fabric-entity-events-v1}'s {@code ServerPlayerEntityMixin} (priority 1000)
 * has captured the untouched vanilla LVT at {@code BlockState.getValue}, then fires Forge's
 * {@code ForgeEventFactory.onPlayerSleepInBed} at method entry.
 */
@Mixin(value = ServerPlayer.class, priority = 1500)
public abstract class ServerPlayerConflictMixin {
    @Inject(
            method = "startSleepInBed(Lnet/minecraft/core/BlockPos;)Lcom/mojang/datafixers/util/Either;",
            at = @At("HEAD"),
            cancellable = true
    )
    private void artynis$onPlayerSleepInBed(
            BlockPos pos, CallbackInfoReturnable<Either<Player.BedSleepingProblem, Unit>> cir) {
        if (!KernelConfig.isEnabled()) {
            return;
        }
        Player.BedSleepingProblem ret = ForgeRuntimeBridge.onPlayerSleepInBed(
                (ServerPlayer) (Object) this, Optional.of(pos));
        if (ret != null) {
            cir.setReturnValue(Either.left(ret));
        }
    }
}
