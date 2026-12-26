package dev.artynis.pilot.insert.mixin;

import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraftforge.common.ForgeHooks;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LivingEntity.class)
public abstract class S1LivingEntityInsertMixin {
    @Unique
    private float pilot$hurtAmount;

    @Inject(
            method = "actuallyHurt",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/entity/LivingEntity;getDamageAfterArmorAbsorb(Lnet/minecraft/world/damagesource/DamageSource;F)F"
            ),
            cancellable = true
    )
    private void pilot$onLivingHurt(DamageSource source, float amount, CallbackInfo ci) {
        float modified = ForgeHooks.onLivingHurt((LivingEntity) (Object) this, source, amount);
        this.pilot$hurtAmount = modified;
        if (modified <= 0.0F) {
            ci.cancel();
        }
    }

    @ModifyArg(
            method = "actuallyHurt",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/entity/LivingEntity;getDamageAfterArmorAbsorb(Lnet/minecraft/world/damagesource/DamageSource;F)F"
            ),
            index = 1
    )
    private float pilot$applyHurtAmount(float original) {
        return this.pilot$hurtAmount;
    }

    @ModifyVariable(
            method = "actuallyHurt",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/entity/LivingEntity;setAbsorptionAmount(F)V",
                    shift = At.Shift.AFTER,
                    ordinal = 0
            ),
            argsOnly = true,
            ordinal = 0
    )
    private float pilot$onLivingDamage(float amount, DamageSource source) {
        return ForgeHooks.onLivingDamage((LivingEntity) (Object) this, source, amount);
    }
}
