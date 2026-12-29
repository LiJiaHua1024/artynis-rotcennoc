package io.github.lijiahua1024.rotcennoc.testmods.misc2.mixin;

import io.github.lijiahua1024.rotcennoc.testmods.misc2.Misc2ProbeState;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.ExplosionDamageCalculator;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Level.class)
abstract class LevelExplodeProbeMixin {
    @Unique
    private Explosion artynis$activeExplosion;

    @ModifyVariable(
            method = "explode(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/damagesource/DamageSource;Lnet/minecraft/world/level/ExplosionDamageCalculator;DDDFZLnet/minecraft/world/level/Level$ExplosionInteraction;Z)Lnet/minecraft/world/level/Explosion;",
            at = @At("STORE"),
            ordinal = 0
    )
    public Explosion artynis$captureExplosion(Explosion explosion) {
        Misc2ProbeState.explodeStoreCalls++;
        artynis$activeExplosion = explosion;
        return explosion;
    }

    @Inject(
            method = "explode(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/damagesource/DamageSource;Lnet/minecraft/world/level/ExplosionDamageCalculator;DDDFZLnet/minecraft/world/level/Level$ExplosionInteraction;Z)Lnet/minecraft/world/level/Explosion;",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/Explosion;explode()V"),
            cancellable = true
    )
    private void artynis$startEvent(Entity source, DamageSource damageSource, ExplosionDamageCalculator calculator,
                                    double x, double y, double z, float radius, boolean fire,
                                    Level.ExplosionInteraction interaction, boolean spawnParticles,
                                    CallbackInfoReturnable<Explosion> cir) {
        Misc2ProbeState.explodeInvokeCalls++;
        if (Misc2ProbeState.explodeCancel) {
            cir.setReturnValue(artynis$activeExplosion);
        }
        artynis$activeExplosion = null;
    }
}
