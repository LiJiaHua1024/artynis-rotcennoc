package io.github.lijiahua1024.rotcennoc.patches.mixin;

import io.github.lijiahua1024.rotcennoc.kernel.KernelConfig;
import io.github.lijiahua1024.rotcennoc.patches.bridge.ForgeRuntimeBridge;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Group 4 (Player#m_8119_ / tick) conflict patch (priority 900):
 * Fires Forge's {@code onPlayerPreTick} / {@code onPlayerPostTick} and bridges
 * {@code SleepingTimeCheckEvent} right before Fabric's priority-1000
 * {@code PlayerEntityMixin#redirectDaySleepCheck} replaces {@code Level.isDay()}.
 */
@Mixin(value = Player.class, priority = 900)
public abstract class PlayerConflictMixin {
    @Inject(method = "tick()V", at = @At("HEAD"))
    private void artynis$onPlayerPreTick(CallbackInfo ci) {
        if (!KernelConfig.isEnabled()) {
            return;
        }
        ForgeRuntimeBridge.onPlayerPreTick((Player) (Object) this);
    }

    @Inject(
            method = "tick()V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/Level;isDay()Z")
    )
    private void artynis$pushSleepingTimeCheck(CallbackInfo ci) {
        if (!KernelConfig.isEnabled()) {
            return;
        }
        Player self = (Player) (Object) this;
        ForgeRuntimeBridge.pushSleepingTimeCheck(self, self.getSleepingPos());
    }

    @Inject(
            method = "tick()V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/Level;isDay()Z", shift = At.Shift.AFTER)
    )
    private void artynis$clearSleepingTimeCheckAfter(CallbackInfo ci) {
        ForgeRuntimeBridge.clearSleepingTimeCheck();
    }

    @Inject(method = "tick()V", at = @At("RETURN"))
    private void artynis$onPlayerPostTick(CallbackInfo ci) {
        ForgeRuntimeBridge.clearSleepingTimeCheck();
        if (!KernelConfig.isEnabled()) {
            return;
        }
        ForgeRuntimeBridge.onPlayerPostTick((Player) (Object) this);
    }
}
