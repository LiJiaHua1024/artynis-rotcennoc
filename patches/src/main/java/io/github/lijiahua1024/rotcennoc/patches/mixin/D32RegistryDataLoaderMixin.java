package io.github.lijiahua1024.rotcennoc.patches.mixin;

import com.google.gson.JsonElement;
import io.github.lijiahua1024.rotcennoc.kernel.bridge.ArtynisD32Bridge;
import net.minecraft.resources.RegistryDataLoader;
import net.minecraft.server.packs.resources.Resource;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.io.BufferedReader;
import java.io.IOException;

/**
 * D32: Skips Forge's {@code ICondition.shouldRegisterEntry} check in
 * {@link RegistryDataLoader#loadRegistryContents} for dynamic registry JSON entries originating
 * from Fabric mod packs, while preserving Forge condition evaluation for vanilla/datapack/Forge packs.
 */
@Mixin(RegistryDataLoader.class)
public abstract class D32RegistryDataLoaderMixin {
    @Redirect(
            method = "loadRegistryContents",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/server/packs/resources/Resource;openAsReader()Ljava/io/BufferedReader;"
            )
    )
    private static BufferedReader artynis$captureRegistryResourceOrigin(Resource resource) throws IOException {
        BufferedReader reader = resource.openAsReader();
        ArtynisD32Bridge.setCurrentRegistryEntryFabric(ArtynisD32Bridge.isFabricModReader(reader));
        return reader;
    }

    @Redirect(
            method = "loadRegistryContents",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraftforge/common/crafting/conditions/ICondition;shouldRegisterEntry(Lcom/google/gson/JsonElement;)Z",
                    remap = false
            )
    )
    private static boolean artynis$skipForgeConditionsForFabricRegistryEntries(JsonElement json) {
        if (ArtynisD32Bridge.consumeCurrentRegistryEntryFabric()) {
            return true;
        }
        return ArtynisD32Bridge.invokeForgeShouldRegisterEntry(json);
    }

    @Inject(method = "loadRegistryContents", at = @At("RETURN"))
    private static void artynis$clearRegistryEntryOrigin(CallbackInfo ci) {
        ArtynisD32Bridge.clearCurrentRegistryEntryFabric();
    }
}
