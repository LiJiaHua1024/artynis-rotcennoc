package io.github.lijiahua1024.rotcennoc.testmods.living2.mixin;

import io.github.lijiahua1024.rotcennoc.testmods.living2.Living2ProbeState;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(LivingEntity.class)
abstract class FallProbeMixin {
    @Inject(method = "causeFallDamage(FFLnet/minecraft/world/damagesource/DamageSource;)Z", at = @At("HEAD"), cancellable = true)
    private void artynis$head(float distance, float damageMultiplier, DamageSource source, CallbackInfoReturnable<Boolean> cir) {
        Living2ProbeState.fallHeadCalls++;
        if (Living2ProbeState.fallCancelHead) {
            cir.setReturnValue(false);
        }
    }

    @ModifyVariable(method = "causeFallDamage(FFLnet/minecraft/world/damagesource/DamageSource;)Z", at = @At("STORE"), ordinal = 0)
    private int artynis$damageStore(int damage) {
        Living2ProbeState.fallStoreCalls++;
        Living2ProbeState.fallLastReceived = damage;
        int result = Living2ProbeState.fallOverrideDamage >= 0 ? Living2ProbeState.fallOverrideDamage : damage;
        Living2ProbeState.fallLastReturned = result;
        return result;
    }
}
