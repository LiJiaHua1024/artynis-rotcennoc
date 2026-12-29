package io.github.lijiahua1024.rotcennoc.testmods.rangedbow.mixin;

import io.github.lijiahua1024.rotcennoc.testmods.rangedbow.RangedBowProbeState;
import net.minecraft.world.entity.ai.goal.RangedBowAttackGoal;
import net.minecraft.world.entity.monster.Monster;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Mimics debugify mc121706 RangedBowAttackGoalMixin: @Shadow field mob typed Monster and
 * @Inject after Monster.lookAt in tick.
 */
@Mixin(RangedBowAttackGoal.class)
abstract class RangedBowProbeMixin<T extends Monster> {
    @Shadow
    @Final
    private T mob;

    @Inject(
            method = "tick",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/entity/monster/Monster;lookAt(Lnet/minecraft/world/entity/Entity;FF)V",
                    shift = At.Shift.AFTER
            )
    )
    private void artynis$lookAtTarget(CallbackInfo ci) {
        RangedBowProbeState.lookAtCalls++;
        mob.getLookControl().setLookAt(mob.getTarget(), 30f, 30f);
    }
}
