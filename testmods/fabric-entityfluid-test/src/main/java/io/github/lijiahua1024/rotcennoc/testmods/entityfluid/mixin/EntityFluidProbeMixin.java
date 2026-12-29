package io.github.lijiahua1024.rotcennoc.testmods.entityfluid.mixin;

import io.github.lijiahua1024.rotcennoc.testmods.entityfluid.EntityFluidProbeState;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.spongepowered.asm.mixin.injection.callback.LocalCapture;

/**
 * Mimics lithium EntityMixin tryShortcutFluidPushing: @Inject at isPushedByFluid with
 * LocalCapture.CAPTURE_FAILHARD in Entity.updateFluidHeightAndDoFluidPushing(TagKey, double).
 */
@Mixin(Entity.class)
abstract class EntityFluidProbeMixin {
    @Inject(
            method = "updateFluidHeightAndDoFluidPushing(Lnet/minecraft/tags/TagKey;D)Z",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/entity/Entity;isPushedByFluid()Z",
                    shift = At.Shift.BEFORE
            ),
            cancellable = true,
            locals = LocalCapture.CAPTURE_FAILHARD
    )
    private void artynis$probeFluid(TagKey<Fluid> tag, double speed, CallbackInfoReturnable<Boolean> cir,
                                    AABB box, int x1, int x2, int y1, int y2, int z1, int z2, double zero) {
        EntityFluidProbeState.injectCalls++;
    }
}
