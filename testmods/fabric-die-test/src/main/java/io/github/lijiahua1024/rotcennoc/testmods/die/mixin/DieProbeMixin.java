package io.github.lijiahua1024.rotcennoc.testmods.die.mixin;

import io.github.lijiahua1024.rotcennoc.testmods.die.DieProbeState;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

@Mixin(LivingEntity.class)
abstract class DieProbeMixin {
    @ModifyVariable(method = "dropAllDeathLoot", at = @At("STORE"), ordinal = 0)
    protected int artynis$probeLooting(int lootingLevel, DamageSource damageSource) {
        DieProbeState.storeCalls++;
        DieProbeState.lastReceived = lootingLevel;
        int result = DieProbeState.boost ? lootingLevel + 2 : lootingLevel;
        DieProbeState.lastReturned = result;
        return result;
    }
}
