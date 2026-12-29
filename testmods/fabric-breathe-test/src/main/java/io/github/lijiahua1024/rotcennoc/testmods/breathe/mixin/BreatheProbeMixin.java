package io.github.lijiahua1024.rotcennoc.testmods.breathe.mixin;

import io.github.lijiahua1024.rotcennoc.testmods.breathe.BreatheProbeState;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

/**
 * Mimics debugify mc93384 LivingEntityMixin: @ModifyArg on Level.addParticle in baseTick
 * index 2, adding the entity eye height to the particle Y coordinate.
 */
@Mixin(LivingEntity.class)
abstract class BreatheProbeMixin {
    @ModifyArg(
            method = "baseTick",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/level/Level;addParticle(Lnet/minecraft/core/particles/ParticleOptions;DDDDDD)V"
            ),
            index = 2
    )
    private double artynis$modifyY(double y) {
        LivingEntity self = (LivingEntity) (Object) this;
        BreatheProbeState.modifyCalls++;
        return y + self.getEyeHeight();
    }
}
