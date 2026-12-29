package io.github.lijiahua1024.rotcennoc.testmods.fabriccompat.mixin;

import io.github.lijiahua1024.rotcennoc.testmods.fabriccompat.CompatTestState;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Scenario 4 (rename): declares a non-@Unique private helper named canUpdate()Z on Entity.
 * Works cleanly on pure Fabric, but collides with Forge's added public boolean Entity#canUpdate()Z
 * (visibility reduction InvalidMixinException) on Artynis unless the compat rename rule rewrites
 * both the declaration and self-call inside this Mixin.
 */
@Mixin(Entity.class)
public abstract class CompatRenameCollisionMixin {
    private boolean canUpdate() {
        return true;
    }

    @Inject(method = "isSprinting", at = @At("HEAD"))
    private void artynisCompatTest$onIsSprinting(CallbackInfoReturnable<Boolean> cir) {
        if (CompatTestState.ACTIVE.get() && this.canUpdate()) {
            CompatTestState.S4_RENAME_HITS.incrementAndGet();
        }
    }
}
