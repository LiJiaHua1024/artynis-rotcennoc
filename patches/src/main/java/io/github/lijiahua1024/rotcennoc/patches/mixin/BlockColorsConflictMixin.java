package io.github.lijiahua1024.rotcennoc.patches.mixin;

import io.github.lijiahua1024.rotcennoc.kernel.KernelConfig;
import io.github.lijiahua1024.rotcennoc.patches.bridge.ClientColorBridge;
import net.minecraft.client.color.block.BlockColors;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Handwritten patch for the BlockColors conflict group. The vanilla IdMapper field and all
 * vanilla method bodies are preserved so fabric-api's shadowed-field mixin applies cleanly;
 * the only observable Forge delta, the RegisterColorHandlersEvent.Block firing inside the
 * createDefault factory, is reinserted at the vanilla return. The delegate-keyed lookup of
 * real Forge is a documented D31 sacrifice: numeric registry ids are constant within a
 * session and fabric-api hard-requires the IdMapper field type.
 */
@Mixin(BlockColors.class)
public abstract class BlockColorsConflictMixin {
    @Inject(method = "createDefault", at = @At("RETURN"))
    private static void artynis$fireBlockColorsInit(CallbackInfoReturnable<BlockColors> cir) {
        if (KernelConfig.isEnabled()) {
            ClientColorBridge.onBlockColorsInit(cir.getReturnValue());
        }
    }
}
