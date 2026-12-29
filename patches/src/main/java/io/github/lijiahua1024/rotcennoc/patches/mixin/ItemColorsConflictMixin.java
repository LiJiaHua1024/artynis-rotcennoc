package io.github.lijiahua1024.rotcennoc.patches.mixin;

import io.github.lijiahua1024.rotcennoc.kernel.KernelConfig;
import io.github.lijiahua1024.rotcennoc.patches.bridge.ClientColorBridge;
import net.minecraft.client.color.block.BlockColors;
import net.minecraft.client.color.item.ItemColors;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Handwritten patch for the ItemColors conflict group, mirroring BlockColorsConflictMixin.
 * Reinserts the RegisterColorHandlersEvent.Item firing at the vanilla createDefault factory
 * return while preserving the vanilla IdMapper field fabric-api shadows. The vanilla factory
 * already receives the BlockColors instance as its parameter, which matches the real Forge
 * hook argument exactly.
 */
@Mixin(ItemColors.class)
public abstract class ItemColorsConflictMixin {
    @Inject(method = "createDefault", at = @At("RETURN"))
    private static void artynis$fireItemColorsInit(BlockColors blockColors, CallbackInfoReturnable<ItemColors> cir) {
        if (KernelConfig.isEnabled()) {
            ClientColorBridge.onItemColorsInit(cir.getReturnValue(), blockColors);
        }
    }
}
