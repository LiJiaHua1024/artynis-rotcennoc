package io.github.lijiahua1024.rotcennoc.patches.mixin;

import io.github.lijiahua1024.rotcennoc.kernel.KernelConfig;
import io.github.lijiahua1024.rotcennoc.patches.bridge.ForgeRuntimeBridge;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Group 4 (Entity#m_5489_ / changeDimension) conflict patch:
 * Keeps vanilla bytecode intact so Fabric {@code fabric-dimensions-v1}'s {@code EntityMixin}
 * ({@code stopEndSpecificBehavior} on {@code Level.END}) applies cleanly. When
 * {@code FabricDimensions.teleport} sets {@code customTeleportTarget}, executes vanilla+Fabric
 * after honoring {@code ForgeHooks.onTravelToDimension}; otherwise delegates directly to Forge's
 * {@code Entity#changeDimension(ServerLevel, ITeleporter)}.
 */
@Mixin(value = Entity.class, priority = 1500)
public abstract class EntityConflictMixin {
    @Inject(
            method = "changeDimension(Lnet/minecraft/server/level/ServerLevel;)Lnet/minecraft/world/entity/Entity;",
            at = @At("HEAD"),
            cancellable = true
    )
    private void artynis$changeDimension(ServerLevel destination, CallbackInfoReturnable<Entity> cir) {
        if (!KernelConfig.isEnabled()) {
            return;
        }
        Entity self = (Entity) (Object) this;
        if (ForgeRuntimeBridge.hasFabricCustomTeleportTarget(self)) {
            if (!ForgeRuntimeBridge.onTravelToDimension(self, destination.dimension())) {
                cir.setReturnValue(null);
            }
            return;
        }
        cir.setReturnValue(ForgeRuntimeBridge.entityChangeDimensionForge(self, destination));
    }
}
