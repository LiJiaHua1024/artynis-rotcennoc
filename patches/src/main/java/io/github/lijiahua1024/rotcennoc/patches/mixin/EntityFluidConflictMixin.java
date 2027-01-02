package io.github.lijiahua1024.rotcennoc.patches.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import io.github.lijiahua1024.rotcennoc.kernel.KernelConfig;
import io.github.lijiahua1024.rotcennoc.patches.bridge.EntityFluidBridge;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Task 23 entityfluid group (Entity#m_204031_ / updateFluidHeightAndDoFluidPushing)
 * conflict patch: keeps the vanilla body, local variable table and isPushedByFluid call
 * so lithium's LocalCapture @Inject still applies, while calling Forge's added
 * updateFluidHeightAndDoFluidPushing() and returning Forge's per-fluid-type result.
 */
@Mixin(value = Entity.class, priority = 1500)
public abstract class EntityFluidConflictMixin {
    @Shadow
    private Level level;

    @Inject(
            method = "updateFluidHeightAndDoFluidPushing(Lnet/minecraft/tags/TagKey;D)Z",
            at = @At("HEAD")
    )
    private void artynis$forgeFluidUpdate(TagKey<Fluid> tag, double scale, CallbackInfoReturnable<Boolean> cir) {
        if (!KernelConfig.isEnabled()) {
            return;
        }
        EntityFluidBridge.begin((Entity) (Object) this, this.level, tag);
    }

    @ModifyReturnValue(
            method = "updateFluidHeightAndDoFluidPushing(Lnet/minecraft/tags/TagKey;D)Z",
            at = @At("RETURN")
    )
    private boolean artynis$forgeFluidResult(boolean original) {
        if (!KernelConfig.isEnabled()) {
            return original;
        }
        return EntityFluidBridge.takeResult(original);
    }

    @WrapOperation(
            method = "updateFluidHeightAndDoFluidPushing(Lnet/minecraft/tags/TagKey;D)Z",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Entity;setDeltaMovement(Lnet/minecraft/world/phys/Vec3;)V")
    )
    private void artynis$skipVanillaMotion(Entity self, Vec3 motion, Operation<Void> original) {
        if (!KernelConfig.isEnabled()) {
            original.call(self, motion);
        }
    }
}
