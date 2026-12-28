package io.github.lijiahua1024.rotcennoc.testmods.adapt.rules.mixin;

import io.github.lijiahua1024.rotcennoc.testmods.adapt.rules.AdaptRulesState;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Triggers Rule 2 (R2_ORDINAL_AND_COUNT_ALIGN):
 * Vanilla LivingEntity#heal has 1 RETURN (ordinal 0). Forge inserts an early-cancel RETURN after
 * ForgeEventFactory.onLivingHeal, shifting the vanilla RETURN to ordinal 1.
 */
@Mixin(LivingEntity.class)
public abstract class Rule2LivingHealMixin {
    @Inject(method = "heal(F)V", at = @At(value = "RETURN", ordinal = 0))
    private void artynisTest$onHealReturn(float amount, CallbackInfo ci) {
        if (AdaptRulesState.ACTIVE.get()) {
            AdaptRulesState.R2_HITS.incrementAndGet();
            AdaptRulesState.r2LastAmount = amount;
        }
    }
}
