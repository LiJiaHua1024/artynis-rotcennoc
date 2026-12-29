package io.github.lijiahua1024.rotcennoc.patches.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import io.github.lijiahua1024.rotcennoc.kernel.KernelConfig;
import io.github.lijiahua1024.rotcennoc.patches.bridge.ForgeRuntimeBridge;
import net.minecraft.world.Container;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Keeps the vanilla int overload call intact for Fabric local-capture mixins, then layers
 * Forge's BLOCK_REACH-derived result onto the two-argument container validity check.
 */
@Mixin(Container.class)
public abstract class ContainerReachMixin {
    @ModifyExpressionValue(
            method = "stillValidBlockEntity(Lnet/minecraft/world/level/block/entity/BlockEntity;Lnet/minecraft/world/entity/player/Player;)Z",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/Container;stillValidBlockEntity(Lnet/minecraft/world/level/block/entity/BlockEntity;Lnet/minecraft/world/entity/player/Player;I)Z"
            )
    )
    private static boolean artynis$useForgeContainerReach(
            boolean original,
            @Local(argsOnly = true) BlockEntity blockEntity,
            @Local(argsOnly = true) Player player
    ) {
        if (!KernelConfig.isEnabled()) {
            return original;
        }
        return ForgeRuntimeBridge.containerStillValidResult(original, blockEntity, player);
    }
}
