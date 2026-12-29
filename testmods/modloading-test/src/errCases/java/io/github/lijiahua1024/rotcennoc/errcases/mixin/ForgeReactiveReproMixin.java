package io.github.lijiahua1024.rotcennoc.errcases.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Injects into LivingEntity#startSleeping (m_5802_, an active D8 conflict method kept vanilla)
 * expecting Forge's IForgeBlockState#setBedOccupied call (mirroring Oculus failing on a D8
 * conflict method in LevelRenderer).
 */
@Mixin(LivingEntity.class)
public abstract class ForgeReactiveReproMixin {
    @Inject(
            method = "m_5802_(Lnet/minecraft/core/BlockPos;)V",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraftforge/common/extensions/IForgeBlockState;setBedOccupied(Lnet/minecraft/world/level/Level;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/entity/LivingEntity;Z)V",
                    remap = false
            ),
            remap = false
    )
    private void artynisReactiveRepro$onStartSleeping(BlockPos pos, CallbackInfo ci) {}
}
