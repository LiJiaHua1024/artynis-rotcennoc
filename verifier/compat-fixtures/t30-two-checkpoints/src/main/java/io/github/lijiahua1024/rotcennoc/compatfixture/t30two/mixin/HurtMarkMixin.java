package io.github.lijiahua1024.rotcennoc.compatfixture.t30two.mixin;

import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.animal.Pig;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Checkpoint 2 (Forge-modified method): injects into LivingEntity#hurt (modified by Forge) and
 * marks damaged pigs with a tag. A script that only exercises TrapdoorLadderMixin misses this
 * checkpoint and must be rejected by the checkpoints gate (D33, task 30 item 2).
 */
@Mixin(LivingEntity.class)
public abstract class HurtMarkMixin {
    @Inject(method = "hurt", at = @At("HEAD"))
    private void t30Two$markHurtPig(DamageSource source, float amount, CallbackInfoReturnable<Boolean> cir) {
        if ((Object) this instanceof Pig pig) {
            pig.addTag("t30_hurt_marked");
        }
    }
}
