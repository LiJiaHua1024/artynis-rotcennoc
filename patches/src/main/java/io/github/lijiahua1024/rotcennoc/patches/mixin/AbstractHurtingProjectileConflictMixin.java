package io.github.lijiahua1024.rotcennoc.patches.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import io.github.lijiahua1024.rotcennoc.kernel.KernelConfig;
import io.github.lijiahua1024.rotcennoc.patches.bridge.ProjectileBridge;
import net.minecraft.world.entity.projectile.AbstractHurtingProjectile;
import net.minecraft.world.phys.HitResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Task 23 projectile group (AbstractHurtingProjectile#m_8119_ / tick) conflict patch:
 * Keeps vanilla bytecode so puzzles-lib's {@code @ModifyVariable(method="tick", at=@At("LOAD"),
 * ordinal=0)} injection still applies, while adding Forge's
 * {@code !ForgeEventFactory.onProjectileImpact(this, hitresult)} gate on the impact check.
 */
@Mixin(value = AbstractHurtingProjectile.class, priority = 1500)
public abstract class AbstractHurtingProjectileConflictMixin {
    @ModifyExpressionValue(
            method = "tick()V",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/phys/HitResult;getType()Lnet/minecraft/world/phys/HitResult$Type;"
            )
    )
    private HitResult.Type artynis$forgeOnProjectileImpact(HitResult.Type original, @Local HitResult hitresult) {
        if (!KernelConfig.isEnabled() || original == HitResult.Type.MISS) {
            return original;
        }
        return ProjectileBridge.onProjectileImpact((AbstractHurtingProjectile) (Object) this, hitresult)
                ? HitResult.Type.MISS
                : original;
    }
}
