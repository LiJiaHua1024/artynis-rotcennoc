package io.github.lijiahua1024.rotcennoc.patches.mixin;

import io.github.lijiahua1024.rotcennoc.kernel.bridge.ArtynisFrapiBridge;
import net.minecraft.client.renderer.ItemBlockRenderTypes;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ItemBlockRenderTypes.class)
public abstract class ExpItemBlockRenderTypesMixin {
    @Inject(method = "getChunkRenderType", at = @At("HEAD"), cancellable = true)
    private static void artynis$expForgeBlockRenderTypes(BlockState state, CallbackInfoReturnable<RenderType> cir) {
        RenderType single = ArtynisFrapiBridge.getSingleForgeRenderLayerOrNull(state);
        if (single != null) {
            cir.setReturnValue(single);
        }
    }
}
