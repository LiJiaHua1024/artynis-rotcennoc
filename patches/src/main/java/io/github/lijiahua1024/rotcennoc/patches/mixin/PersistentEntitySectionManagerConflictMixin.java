package io.github.lijiahua1024.rotcennoc.patches.mixin;

import io.github.lijiahua1024.rotcennoc.kernel.KernelConfig;
import io.github.lijiahua1024.rotcennoc.patches.bridge.EntityJoinBridge;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.entity.EntityAccess;
import net.minecraft.world.level.entity.PersistentEntitySectionManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Task 23 persistent_entity group (PersistentEntitySectionManager#m_157538_ / addEntity)
 * conflict patch: keeps the vanilla body so lithium's and architectury-api's injections at
 * {@code EntityAccess.setLevelCallback} and {@code SectionPos.asLong} still apply, while
 * posting Forge's {@code EntityJoinLevelEvent} at HEAD and refusing the add when canceled.
 */
@Mixin(value = PersistentEntitySectionManager.class, priority = 1500)
public abstract class PersistentEntitySectionManagerConflictMixin {
    @Inject(
            method = "addEntity(Lnet/minecraft/world/level/entity/EntityAccess;Z)Z",
            at = @At("HEAD"),
            cancellable = true
    )
    private void artynis$forgeEntityJoinLevelEvent(EntityAccess entityAccess, boolean loadedFromDisk,
                                                   CallbackInfoReturnable<Boolean> cir) {
        if (!KernelConfig.isEnabled()) {
            return;
        }
        if (entityAccess instanceof Entity entity
                && EntityJoinBridge.postEntityJoinLevel(entity, entity.level(), loadedFromDisk)) {
            cir.setReturnValue(false);
        }
    }
}
