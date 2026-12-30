package io.github.lijiahua1024.rotcennoc.patches.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import io.github.lijiahua1024.rotcennoc.kernel.KernelConfig;
import io.github.lijiahua1024.rotcennoc.patches.bridge.BlocksBridge;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.PoweredRailBlock;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Task 23 blocks group (Blocks#<clinit>) conflict patch:
 * keeps the vanilla class initializer and its BlockState.initCache calls so modernfix's
 * @Redirect still applies, while constructing powered_rail with Forge's
 * (Properties, true) constructor so isActivatorRail() matches Forge.
 */
@Mixin(value = Blocks.class, priority = 1500)
public abstract class BlocksConflictMixin {
    @WrapOperation(
            method = "<clinit>",
            at = @At(value = "NEW", target = "Lnet/minecraft/world/level/block/PoweredRailBlock;", ordinal = 0)
    )
    private static PoweredRailBlock artynis$poweredRail(BlockBehaviour.Properties properties, Operation<PoweredRailBlock> original) {
        if (!KernelConfig.isEnabled()) {
            return original.call(properties);
        }
        return BlocksBridge.newPoweredRail(properties);
    }
}
