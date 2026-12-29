package io.github.lijiahua1024.rotcennoc.testmods.living2.mixin;

import io.github.lijiahua1024.rotcennoc.testmods.living2.Living2ProbeState;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

@Mixin(LivingEntity.class)
abstract class MobEffectProbeMixin {
    @ModifyVariable(
            method = "addEffect(Lnet/minecraft/world/effect/MobEffectInstance;Lnet/minecraft/world/entity/Entity;)Z",
            at = @At("STORE"),
            ordinal = 1
    )
    private MobEffectInstance artynis$oldEffect(MobEffectInstance oldEffectInstance, MobEffectInstance effectInstance, Entity entity) {
        Living2ProbeState.effectStoreCalls++;
        Living2ProbeState.effectLastOldPresent = oldEffectInstance != null;
        Living2ProbeState.effectLastNewAmplifier = effectInstance.getAmplifier();
        return oldEffectInstance;
    }
}
