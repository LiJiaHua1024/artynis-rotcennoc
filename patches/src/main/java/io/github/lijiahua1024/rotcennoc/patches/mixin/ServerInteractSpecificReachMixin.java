package io.github.lijiahua1024.rotcennoc.patches.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import io.github.lijiahua1024.rotcennoc.kernel.KernelConfig;
import io.github.lijiahua1024.rotcennoc.patches.bridge.ForgeRuntimeBridge;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Adds Forge's EntityInteractSpecific hook immediately before the preserved vanilla
 * Entity.interactAt call inside the interact packet handler's vector-specific lambda.
 */
@Mixin(targets = "net.minecraft.server.network.ServerGamePacketListenerImpl$1")
public abstract class ServerInteractSpecificReachMixin {
    @WrapOperation(
            method = "method_33898(Lnet/minecraft/world/phys/Vec3;Lnet/minecraft/server/level/ServerPlayer;Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/InteractionHand;)Lnet/minecraft/world/InteractionResult;",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/entity/Entity;interactAt(Lnet/minecraft/world/entity/player/Player;Lnet/minecraft/world/phys/Vec3;Lnet/minecraft/world/InteractionHand;)Lnet/minecraft/world/InteractionResult;"
            )
    )
    private static InteractionResult artynis$fireInteractSpecific(
            Entity entity,
            Player player,
            Vec3 localPos,
            InteractionHand hand,
            Operation<InteractionResult> operation
    ) {
        System.err.println("[T13DBG] fireInteractSpecific wrap hit entity=" + entity + " kernel=" + KernelConfig.isEnabled());
        if (KernelConfig.isEnabled()) {
            InteractionResult hookResult = ForgeRuntimeBridge.onInteractEntityAt(player, entity, localPos, hand);
            if (hookResult != null) {
                return hookResult;
            }
        }
        return operation.call(entity, player, localPos, hand);
    }
}
