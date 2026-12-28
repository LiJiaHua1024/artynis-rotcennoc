package io.github.lijiahua1024.rotcennoc.patches.mixin;

import com.google.gson.Gson;
import io.github.lijiahua1024.rotcennoc.kernel.bridge.ArtynisD32Bridge;
import net.minecraft.client.renderer.block.model.BlockModel;
import net.minecraft.util.GsonHelper;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.io.Reader;

/**
 * D32 (client): Deserializes Fabric mod block/item models with vanilla {@link BlockModel#GSON}
 * rather than Forge's {@code ExtendedBlockModelDeserializer}, ignoring Forge-only {@code "loader"}
 * fields while keeping full Forge model loader support for vanilla/user resource packs and Forge mods.
 */
@Mixin(BlockModel.class)
public abstract class D32BlockModelMixin {
    @Shadow
    @Final
    private static Gson GSON;

    @Inject(method = "fromStream", at = @At("HEAD"), cancellable = true)
    private static void artynis$deserializeFabricModelWithVanillaGson(
            Reader reader, CallbackInfoReturnable<BlockModel> cir
    ) {
        if (ArtynisD32Bridge.isFabricModReader(reader)) {
            cir.setReturnValue(GsonHelper.fromJson(GSON, reader, BlockModel.class));
        }
    }
}
