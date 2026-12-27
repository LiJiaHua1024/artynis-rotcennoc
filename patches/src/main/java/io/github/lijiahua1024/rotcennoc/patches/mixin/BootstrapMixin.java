package io.github.lijiahua1024.rotcennoc.patches.mixin;

import io.github.lijiahua1024.rotcennoc.kernel.bridge.ArtynisForgeBootstrap;
import net.minecraft.server.Bootstrap;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Hand-written conflict patch (Bootstrap.bootStrap):
 * Runs inside the {@code if (!isBootstrapped)} block right after Forge's GameData.vanillaSnapshot()
 * and NetworkHooks.init() (immediately after {@code bootstrapDuration.set(...)}) to temporarily
 * unlock Forge's NamespacedWrapper registries so Fabric mod initializers can register entries into
 * BuiltInRegistries before Forge mod loading re-locks them.
 *
 * Injecting inside {@code if (!isBootstrapped)} rather than at {@code @At("TAIL")} avoids firing
 * prematurely on recursive re-entrant {@code Bootstrap.bootStrap()} calls triggered during
 * {@code BuiltInRegistries.bootStrap()} before {@code GameData.vanillaSnapshot()} runs.
 */
@Mixin(value = Bootstrap.class, priority = 1100)
public abstract class BootstrapMixin {
    @Inject(
            method = "bootStrap",
            at = @At(
                    value = "INVOKE",
                    target = "Ljava/util/concurrent/atomic/AtomicLong;set(J)V",
                    shift = At.Shift.AFTER
            )
    )
    private static void artynis$unlockRegistriesForFabricInit(CallbackInfo ci) {
        ArtynisForgeBootstrap.unlockRegistriesForFabricInit();
    }
}
