package io.github.lijiahua1024.rotcennoc.patches.mixin;

import io.github.lijiahua1024.rotcennoc.kernel.bridge.ArtynisForgeBootstrap;
import net.minecraft.server.Bootstrap;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Hand-written conflict patch (Bootstrap.bootStrap):
 * 1. Right before {@code FireBlock.bootStrap()} (which triggers {@code Blocks.<clinit>()} before
 *    {@code BuiltInRegistries.bootStrap()} runs), pre-registers {@code forge:fluid_type} and
 *    ForgeMod's 3 vanilla FluidTypes (D27) so mods that query fluid path types during
 *    {@code BlockStateBase.initCache()} inside {@code Blocks.<clinit>()} succeed without FluidMixin.
 * 2. Inside the {@code if (!isBootstrapped)} block right after Forge's GameData.vanillaSnapshot()
 *    and NetworkHooks.init() (immediately after {@code bootstrapDuration.set(...)}) temporarily
 *    unlocks Forge's NamespacedWrapper registries and pre-registers all remaining ForgeMod built-in
 *    registries/entries (D27) so Fabric mod initializers can register entries into BuiltInRegistries
 *    and read Forge built-in entries before Forge mod loading re-locks them.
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
                    target = "Lnet/minecraft/world/level/block/FireBlock;bootStrap()V"
            )
    )
    private static void artynis$preRegisterForgeFluidTypesBeforeBlocks(CallbackInfo ci) {
        ArtynisForgeBootstrap.preRegisterForgeFluidTypes();
    }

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
