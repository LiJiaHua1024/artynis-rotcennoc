package io.github.lijiahua1024.rotcennoc.patches.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import io.github.lijiahua1024.rotcennoc.kernel.KernelConfig;
import io.github.lijiahua1024.rotcennoc.patches.bridge.ExplosionStartBridge;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.ExplosionDamageCalculator;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.spongepowered.asm.mixin.injection.callback.LocalCapture;

/**
 * Task 23 misc2 group (Level#m_255278_ / explode) conflict patch:
 * keeps the vanilla body so architectury's LocalCapture at Explosion.explode() and puzzles-lib's
 * Explosion STORE modifier still apply, while firing Forge's EntityMobGriefingEvent for MOB
 * explosions and ExplosionEvent.Start before the explosion runs.
 */
@Mixin(value = Level.class, priority = 1500)
public abstract class LevelExplodeConflictMixin {
    @Inject(
            method = "explode(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/damagesource/DamageSource;Lnet/minecraft/world/level/ExplosionDamageCalculator;DDDFZLnet/minecraft/world/level/Level$ExplosionInteraction;Z)Lnet/minecraft/world/level/Explosion;",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/Explosion;explode()V"),
            cancellable = true,
            locals = LocalCapture.CAPTURE_FAILHARD
    )
    private void artynis$forgeExplosionStart(Entity entity, DamageSource source, ExplosionDamageCalculator calculator,
                                             double x, double y, double z, float radius, boolean fire,
                                             Level.ExplosionInteraction interaction, boolean spawnParticles,
                                             CallbackInfoReturnable<Explosion> cir,
                                             Explosion.BlockInteraction blockInteraction, Explosion explosion) {
        if (KernelConfig.isEnabled() && ExplosionStartBridge.onExplosionStart((Level) (Object) this, explosion)) {
            cir.setReturnValue(explosion);
        }
    }

    @WrapOperation(
            method = "explode(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/damagesource/DamageSource;Lnet/minecraft/world/level/ExplosionDamageCalculator;DDDFZLnet/minecraft/world/level/Level$ExplosionInteraction;Z)Lnet/minecraft/world/level/Explosion;",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/GameRules;getBoolean(Lnet/minecraft/world/level/GameRules$Key;)Z")
    )
    private boolean artynis$forgeMobGriefing(GameRules rules, GameRules.Key<GameRules.BooleanValue> key,
                                             Operation<Boolean> original, @Local(argsOnly = true) Entity source) {
        if (!KernelConfig.isEnabled()) {
            return original.call(rules, key);
        }
        if (key == GameRules.RULE_MOBGRIEFING) {
            return ExplosionStartBridge.getMobGriefingEvent((Level) (Object) this, source);
        }
        return original.call(rules, key);
    }
}
