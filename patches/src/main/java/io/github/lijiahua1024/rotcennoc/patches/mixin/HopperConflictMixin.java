package io.github.lijiahua1024.rotcennoc.patches.mixin;

import io.github.lijiahua1024.rotcennoc.kernel.KernelConfig;
import io.github.lijiahua1024.rotcennoc.patches.bridge.ForgeRuntimeBridge;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.Hopper;
import net.minecraft.world.level.block.entity.HopperBlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Group 3 (HopperBlockEntity) conflict patch:
 * Invokes Forge's {@code VanillaInventoryCodeHooks.extractHook} at HEAD of {@code suckInItems}
 * without altering the method's LVT so Fabric {@code fabric-transfer-api-v1}'s
 * {@code HopperBlockEntityMixin#hookExtract} continues to run when no Forge {@code IItemHandler}
 * capability is present above the hopper.
 */
@Mixin(value = HopperBlockEntity.class, priority = 1500)
public abstract class HopperConflictMixin {
    @Inject(
            method = "suckInItems(Lnet/minecraft/world/level/Level;Lnet/minecraft/world/level/block/entity/Hopper;)Z",
            at = @At("HEAD"),
            cancellable = true
    )
    private static void artynis$extractHook(Level level, Hopper hopper, CallbackInfoReturnable<Boolean> cir) {
        if (!KernelConfig.isEnabled()) {
            return;
        }
        Boolean ret = ForgeRuntimeBridge.hopperExtractHook(level, hopper);
        if (ret != null) {
            cir.setReturnValue(ret);
        }
    }
}
