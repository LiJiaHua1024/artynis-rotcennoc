package io.github.lijiahua1024.rotcennoc.testmods.adapt.rules.mixin;

import io.github.lijiahua1024.rotcennoc.testmods.adapt.rules.AdaptRulesState;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.LocalCapture;

/**
 * Triggers Rule 4 (R4_LOCAL_CAPTURE_AND_LVT, 4A LocalCapture -> @Local bridge):
 * Forge inserts LivingKnockBackEvent at slot 7 of LivingEntity#knockback, shifting vanilla
 * Vec3 locals vec3 and vec31 from slots 7,8 to slots 8,9.
 */
@Mixin(LivingEntity.class)
public abstract class Rule4LivingKnockbackMixin {
    @Inject(
            method = "knockback(DDD)V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/LivingEntity;setDeltaMovement(DDD)V"),
            locals = LocalCapture.CAPTURE_FAILHARD
    )
    private void artynisTest$onKnockback(
            double strength, double x, double z, CallbackInfo ci, Vec3 vec3, Vec3 vec31
    ) {
        if (AdaptRulesState.ACTIVE.get()) {
            AdaptRulesState.R4_HITS.incrementAndGet();
            AdaptRulesState.r4CapturedVec3X = vec3.x;
            AdaptRulesState.r4CapturedVec31Len = vec31.length();
        }
    }
}
