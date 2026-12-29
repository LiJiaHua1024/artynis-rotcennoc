package io.github.lijiahua1024.rotcennoc.testmods.projectile.mixin;

import io.github.lijiahua1024.rotcennoc.testmods.projectile.ProjectileProbeState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.projectile.AbstractHurtingProjectile;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

@Mixin(AbstractHurtingProjectile.class)
abstract class AbstractHurtingProjectileProbeMixin {
    @ModifyVariable(method = "tick", at = @At(value = "LOAD", ordinal = 0), ordinal = 0)
    public HitResult artynis$probeImpact(HitResult hitResult) {
        if (!ProjectileProbeState.interrupt || hitResult.getType() == HitResult.Type.MISS) {
            return hitResult;
        }
        return BlockHitResult.miss(hitResult.getLocation(), Direction.NORTH, BlockPos.containing(hitResult.getLocation()));
    }
}
