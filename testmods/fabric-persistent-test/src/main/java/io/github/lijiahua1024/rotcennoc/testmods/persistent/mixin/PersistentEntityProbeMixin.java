package io.github.lijiahua1024.rotcennoc.testmods.persistent.mixin;

import io.github.lijiahua1024.rotcennoc.testmods.persistent.PersistentEntityProbeState;
import net.minecraft.world.level.entity.EntityAccess;
import net.minecraft.world.level.entity.PersistentEntitySectionManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(PersistentEntitySectionManager.class)
abstract class PersistentEntityProbeMixin {
    @Inject(
            method = "addEntity",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/level/entity/EntityAccess;setLevelCallback(Lnet/minecraft/world/level/entity/EntityInLevelCallback;)V"
            )
    )
    private void artynis$probeSetLevelCallback(EntityAccess entityAccess, boolean loadedFromDisk,
                                               CallbackInfoReturnable<Boolean> cir) {
        PersistentEntityProbeState.seenSetLevelCallback = true;
    }

    @Inject(
            method = "addEntity",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/core/SectionPos;asLong(Lnet/minecraft/core/BlockPos;)J"
            )
    )
    private void artynis$probeAsLong(EntityAccess entityAccess, boolean loadedFromDisk,
                                     CallbackInfoReturnable<Boolean> cir) {
        PersistentEntityProbeState.seenAsLong = true;
    }
}
