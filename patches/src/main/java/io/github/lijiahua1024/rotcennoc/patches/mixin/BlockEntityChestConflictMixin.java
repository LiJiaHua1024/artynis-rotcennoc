package io.github.lijiahua1024.rotcennoc.patches.mixin;

import io.github.lijiahua1024.rotcennoc.kernel.KernelConfig;
import io.github.lijiahua1024.rotcennoc.patches.bridge.ChestBlockEntityBridge;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Task 23 chest group (ChestBlockEntity#m_155250_ / setBlockState) conflict patch:
 * keeps the Forge-added ChestBlockEntity override out of the class so lithium's
 * @Intrinsic setBlockState mixin applies, and performs Forge's chestHandler invalidation
 * after the inherited BlockEntity.setBlockState returns.
 */
@Mixin(value = BlockEntity.class, priority = 1500)
public abstract class BlockEntityChestConflictMixin {
    @Inject(
            method = "setBlockState(Lnet/minecraft/world/level/block/state/BlockState;)V",
            at = @At("RETURN")
    )
    private void artynis$invalidateChestHandler(BlockState state, CallbackInfo ci) {
        if (!KernelConfig.isEnabled()) {
            return;
        }
        if ((Object) this instanceof ChestBlockEntity) {
            ChestBlockEntityBridge.onSetBlockState(this);
        }
    }
}
