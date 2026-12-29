package io.github.lijiahua1024.rotcennoc.patches.mixin;

import io.github.lijiahua1024.rotcennoc.kernel.KernelConfig;
import io.github.lijiahua1024.rotcennoc.patches.bridge.LivingFallBridge;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Task 23 living2 group (LivingEntity#m_142535_ / causeFallDamage) conflict patch:
 * keeps the vanilla body and int STORE so balm's @ModifyVariable(method="causeFallDamage",
 * at=@At("STORE"), ordinal=0) still applies, while firing Forge's LivingFallEvent at HEAD
 * and applying its distance / damage multiplier overrides before the super call.
 */
@Mixin(value = LivingEntity.class, priority = 1500)
public abstract class LivingEntityFallConflictMixin {
    @Unique
    private static final ThreadLocal<float[]> artynis$fallParams = new ThreadLocal<>();

    @Inject(method = "causeFallDamage(FFLnet/minecraft/world/damagesource/DamageSource;)Z", at = @At("HEAD"), cancellable = true)
    private void artynis$forgeLivingFall(float distance, float damageMultiplier, DamageSource source,
                                         CallbackInfoReturnable<Boolean> cir) {
        artynis$fallParams.remove();
        if (!KernelConfig.isEnabled()) {
            return;
        }
        float[] result = LivingFallBridge.onLivingFall((LivingEntity) (Object) this, distance, damageMultiplier);
        if (result == null) {
            cir.setReturnValue(false);
            return;
        }
        if (result[0] != distance || result[1] != damageMultiplier) {
            artynis$fallParams.set(result);
        }
    }

    @ModifyVariable(
            method = "causeFallDamage(FFLnet/minecraft/world/damagesource/DamageSource;)Z",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Entity;causeFallDamage(FFLnet/minecraft/world/damagesource/DamageSource;)Z"),
            argsOnly = true,
            ordinal = 0
    )
    private float artynis$fallDistance(float original) {
        if (!KernelConfig.isEnabled()) {
            return original;
        }
        float[] result = artynis$fallParams.get();
        return result != null ? result[0] : original;
    }

    @ModifyVariable(
            method = "causeFallDamage(FFLnet/minecraft/world/damagesource/DamageSource;)Z",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Entity;causeFallDamage(FFLnet/minecraft/world/damagesource/DamageSource;)Z"),
            argsOnly = true,
            ordinal = 1
    )
    private float artynis$fallMultiplier(float original) {
        if (!KernelConfig.isEnabled()) {
            return original;
        }
        float[] result = artynis$fallParams.get();
        return result != null ? result[1] : original;
    }

    @Inject(method = "causeFallDamage(FFLnet/minecraft/world/damagesource/DamageSource;)Z", at = @At("RETURN"))
    private void artynis$clearFall(float distance, float damageMultiplier, DamageSource source,
                                   CallbackInfoReturnable<Boolean> cir) {
        artynis$fallParams.remove();
    }
}
