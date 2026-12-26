package io.github.lijiahua1024.rotcennoc.patches.mixin;

import io.github.lijiahua1024.rotcennoc.kernel.bridge.ArtynisForgeBootstrap;
import net.minecraft.core.registries.BuiltInRegistries;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Defers Fabric API's early BuiltInRegistries.freeze() call at Minecraft.run() HEAD until
 * ClientModLoader's initial resource reload (LOAD + COMPLETE + GameData.freezeData()) finishes
 * at Minecraft.onGameLoadFinished(), preventing premature root registry freeze on client.
 */
@Mixin(BuiltInRegistries.class)
public abstract class BuiltInRegistriesMixin {
    @Inject(method = "freeze", at = @At("HEAD"), cancellable = true)
    private static void artynis$deferClientRegistryFreeze(CallbackInfo ci) {
        if (ArtynisForgeBootstrap.shouldDeferClientRegistryFreeze()) {
            ci.cancel();
        }
    }
}
