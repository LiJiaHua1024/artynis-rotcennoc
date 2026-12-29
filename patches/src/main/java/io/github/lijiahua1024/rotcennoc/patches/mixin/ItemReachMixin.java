package io.github.lijiahua1024.rotcennoc.patches.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import io.github.lijiahua1024.rotcennoc.kernel.KernelConfig;
import io.github.lijiahua1024.rotcennoc.patches.bridge.ForgeRuntimeBridge;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Preserves all four vanilla 5.0 constants used by reach mods. The Forge reach is applied as
 * a ratio around the original ray endpoint operation, so constant modifications remain chained.
 */
@Mixin(Item.class)
public abstract class ItemReachMixin {
    @WrapOperation(
            method = "getPlayerPOVHitResult(Lnet/minecraft/world/level/Level;Lnet/minecraft/world/entity/player/Player;Lnet/minecraft/world/level/ClipContext$Fluid;)Lnet/minecraft/world/phys/BlockHitResult;",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/phys/Vec3;add(DDD)Lnet/minecraft/world/phys/Vec3;"
            )
    )
    private static Vec3 artynis$scaleRayEndToForgeReach(
            Vec3 eyePos,
            double x,
            double y,
            double z,
            Operation<Vec3> operation,
            @Local(argsOnly = true) Player player
    ) {
        Vec3 original = operation.call(eyePos, x, y, z);
        if (!KernelConfig.isEnabled()) {
            return original;
        }
        double forgeLength = ForgeRuntimeBridge.blockReachAttributeValue(player) + 0.5D;
        double scale = forgeLength / 5.0D;
        if (scale == 1.0D) {
            return original;
        }
        return eyePos.add(original.subtract(eyePos).scale(scale));
    }
}
