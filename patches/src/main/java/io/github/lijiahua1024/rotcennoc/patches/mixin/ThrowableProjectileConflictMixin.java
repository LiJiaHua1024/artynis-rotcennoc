package io.github.lijiahua1024.rotcennoc.patches.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import io.github.lijiahua1024.rotcennoc.kernel.KernelConfig;
import io.github.lijiahua1024.rotcennoc.patches.bridge.ProjectileBridge;
import net.minecraft.world.entity.projectile.ThrowableProjectile;
import net.minecraft.world.phys.HitResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Task 23 projectile group (ThrowableProjectile#m_8119_ / tick) conflict patch:
 * Keeps vanilla bytecode so cobblemon-style {@code @ModifyVariable(method="tick", at=@At("STORE"),
 * ordinal=0)} injections still apply, while adding Forge's
 * {@code !ForgeEventFactory.onProjectileImpact(this, hitresult)} gate on the second impact check.
 */
@Mixin(value = ThrowableProjectile.class, priority = 1500)
public abstract class ThrowableProjectileConflictMixin {
    @ModifyExpressionValue(
            method = "tick()V",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/phys/HitResult;getType()Lnet/minecraft/world/phys/HitResult$Type;",
                    ordinal = 1
            )
    )
    private HitResult.Type artynis$forgeOnProjectileImpact(HitResult.Type original, @Local HitResult hitresult) {
        if (!KernelConfig.isEnabled() || original == HitResult.Type.MISS) {
            return original;
        }
        return ProjectileBridge.onProjectileImpact((ThrowableProjectile) (Object) this, hitresult)
                ? HitResult.Type.MISS
                : original;
    }
}
