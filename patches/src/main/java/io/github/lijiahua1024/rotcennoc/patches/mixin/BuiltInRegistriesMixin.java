package io.github.lijiahua1024.rotcennoc.patches.mixin;

import io.github.lijiahua1024.rotcennoc.kernel.bridge.ArtynisForgeBootstrap;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Coordinates BuiltInRegistries.freeze() and BuiltInRegistries.validate() between Fabric API's
 * deferred registry lifecycle and Forge's custom registries:
 *   1. On client, defers Fabric API's early freeze()/validate() at Minecraft.run() HEAD until
 *      ClientModLoader's initial resource reload completes at Minecraft.onGameLoadFinished().
 *   2. On both sides, preserves strict validation for all vanilla registries and all DefaultedRegistry
 *      defaults while allowing legitimately empty custom Forge registries (e.g. forge:entity_data_serializers,
 *      forge:global_loot_modifier_serializers) that on real Forge are registered after Bootstrap.validate().
 */
@Mixin(BuiltInRegistries.class)
public abstract class BuiltInRegistriesMixin {
    @Inject(method = "freeze", at = @At("HEAD"), cancellable = true)
    private static void artynis$deferClientRegistryFreeze(CallbackInfo ci) {
        if (ArtynisForgeBootstrap.shouldDeferClientRegistryFreeze()) {
            ci.cancel();
        }
    }

    @Inject(method = "validate", at = @At("HEAD"), cancellable = true)
    private static <T extends Registry<?>> void artynis$validateWithForgeRegistries(Registry<T> registry, CallbackInfo ci) {
        if (ArtynisForgeBootstrap.shouldDeferClientRegistryFreeze()) {
            ci.cancel();
            return;
        }
        if (ArtynisForgeBootstrap.validateBuiltInRegistries(registry)) {
            ci.cancel();
        }
    }
}
