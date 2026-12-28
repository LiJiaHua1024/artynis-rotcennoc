package io.github.lijiahua1024.rotcennoc.patches.mixin;

import io.github.lijiahua1024.rotcennoc.kernel.bridge.ArtynisD32Bridge;
import io.github.lijiahua1024.rotcennoc.kernel.bridge.D32ResourceAccess;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.PackResources;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.resources.Resource;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.io.BufferedReader;

/**
 * D32: Tracks pack-origin metadata directly on {@link Resource} instances and wraps
 * {@link Resource#openAsReader()} in {@link ArtynisD32Bridge.FabricOriginBufferedReader} when the
 * resource comes from a Fabric mod pack, so downstream readers such as {@code BlockModel.fromStream}
 * and {@code RegistryDataLoader.loadRegistryContents} observe origin cleanly across worker threads.
 */
@Mixin(Resource.class)
public abstract class D32ResourceMixin implements D32ResourceAccess {
    @Shadow
    public abstract PackResources source();

    @Unique
    private byte artynis$fabricOrigin = 0; // 0 = unset, 1 = non-fabric, 2 = fabric

    @Override
    public void artynis$stampPackOrigin(PackType packType, ResourceLocation resourceId) {
        if (this.artynis$fabricOrigin == 0) {
            this.artynis$fabricOrigin = ArtynisD32Bridge.isFabricModPack(this.source(), packType, resourceId)
                    ? (byte) 2
                    : (byte) 1;
        }
    }

    @Override
    public boolean artynis$isFabricModResource() {
        if (this.artynis$fabricOrigin == 0) {
            this.artynis$fabricOrigin = ArtynisD32Bridge.isFabricModPack(this.source(), null, null)
                    ? (byte) 2
                    : (byte) 1;
        }
        return this.artynis$fabricOrigin == 2;
    }

    @Inject(method = "openAsReader", at = @At("RETURN"), cancellable = true)
    private void artynis$wrapFabricOriginReader(CallbackInfoReturnable<BufferedReader> cir) {
        BufferedReader reader = cir.getReturnValue();
        if (reader != null
                && !(reader instanceof ArtynisD32Bridge.FabricOriginBufferedReader)
                && this.artynis$isFabricModResource()) {
            cir.setReturnValue(new ArtynisD32Bridge.FabricOriginBufferedReader(reader));
        }
    }
}
