package io.github.lijiahua1024.rotcennoc.patches.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import io.github.lijiahua1024.rotcennoc.kernel.KernelConfig;
import io.github.lijiahua1024.rotcennoc.patches.bridge.ForgeRuntimeBridge;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Keeps the vanilla reach field, the 64.0 inner distance check, and the entity AABB call as
 * Fabric injection anchors while substituting Forge's raw reach-attribute validation.
 */
@Mixin(ServerGamePacketListenerImpl.class)
public abstract class ServerGamePacketListenerReachMixin {
    @Shadow
    public ServerPlayer player;

    @ModifyExpressionValue(
            method = "handleUseItemOn(Lnet/minecraft/network/protocol/game/ServerboundUseItemOnPacket;)V",
            at = @At(
                    value = "FIELD",
                    target = "Lnet/minecraft/server/network/ServerGamePacketListenerImpl;MAX_INTERACTION_DISTANCE:D"
            )
    )
    private double artynis$useItemReachSquared(double original) {
        if (!KernelConfig.isEnabled()) {
            return original;
        }
        return ForgeRuntimeBridge.scaleBlockReachSquared(original, this.player, 1.5D);
    }

    @ModifyExpressionValue(
            method = "handleUseItemOn(Lnet/minecraft/network/protocol/game/ServerboundUseItemOnPacket;)V",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/server/level/ServerPlayer;distanceToSqr(DDD)D"
            )
    )
    private double artynis$removeInnerFeetDistanceCap(double original) {
        if (!KernelConfig.isEnabled()) {
            return original;
        }
        return 0.0D;
    }

    @ModifyExpressionValue(
            method = "handleInteract(Lnet/minecraft/network/protocol/game/ServerboundInteractPacket;)V",
            at = @At(
                    value = "FIELD",
                    target = "Lnet/minecraft/server/network/ServerGamePacketListenerImpl;MAX_INTERACTION_DISTANCE:D"
            )
    )
    private double artynis$entityReachSquared(double original) {
        System.err.println("[T13DBG] entityReachSquared injection hit original=" + original + " kernel=" + KernelConfig.isEnabled());
        if (!KernelConfig.isEnabled()) {
            return original;
        }
        return ForgeRuntimeBridge.scaleEntityReachSquared(original, this.player, 3.0D);
    }

    @WrapOperation(
            method = "handleInteract(Lnet/minecraft/network/protocol/game/ServerboundInteractPacket;)V",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/phys/AABB;distanceToSqr(Lnet/minecraft/world/phys/Vec3;)D"
            )
    )
    private double artynis$useForgeEntityPickRadius(
            AABB boundingBox,
            Vec3 eyePos,
            Operation<Double> operation,
            @Local(index = 3) Entity entity
    ) {
        double original = operation.call(boundingBox, eyePos);
        System.err.println("[T13DBG] pickRadius wrap hit original=" + original + " entity=" + entity + " kernel=" + KernelConfig.isEnabled());
        if (!KernelConfig.isEnabled()) {
            return original;
        }
        return ForgeRuntimeBridge.entityReachDistanceSqr(boundingBox, eyePos, entity, original);
    }
}
