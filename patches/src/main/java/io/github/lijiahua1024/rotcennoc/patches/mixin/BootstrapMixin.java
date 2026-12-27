package io.github.lijiahua1024.rotcennoc.patches.mixin;

import io.github.lijiahua1024.rotcennoc.kernel.bridge.ArtynisForgeBootstrap;
import net.minecraft.server.Bootstrap;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Hand-written conflict patch (Bootstrap.bootStrap):
 * Runs after Forge's GameData.vanillaSnapshot() (and Fabric API's BootstrapMixin at default priority 1000)
 * to temporarily unlock Forge's 27 NamespacedWrapper registries so Fabric mod initializers can register
 * entries into BuiltInRegistries before Forge mod loading re-locks them.
 */
@Mixin(value = Bootstrap.class, priority = 1100)
public abstract class BootstrapMixin {
    @Inject(method = "bootStrap", at = @At("TAIL"))
    private static void artynis$unlockRegistriesForFabricInit(CallbackInfo ci) {
        ArtynisForgeBootstrap.unlockRegistriesForFabricInit();
    }
}
