package io.github.lijiahua1024.rotcennoc.patches.mixin;

import io.github.lijiahua1024.rotcennoc.kernel.bridge.ArtynisForgeBootstrap;
import net.minecraft.server.Main;
import net.minecraft.world.level.storage.LevelStorageSource;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Hand-written conflict patch (net.minecraft.server.Main#main, D16 entrypoint method):
 * Preserves Fabric Loader's Hooks.startServer() injection before Util.startTimerHackThread(),
 * then invokes Forge's ServerModLoader.load() right after Util.startTimerHackThread() and
 * LevelStorageAccess.readAdditionalLevelSaveData() right after creating LevelStorageAccess.
 */
@Mixin(Main.class)
public abstract class MainMixin {
    @Inject(
            method = "main",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/Util;startTimerHackThread()V",
                    shift = At.Shift.AFTER
            )
    )
    private static void artynis$loadServerMods(String[] args, CallbackInfo ci) {
        ArtynisForgeBootstrap.loadServerMods(args);
    }

    @ModifyVariable(
            method = "main",
            at = @At("STORE"),
            ordinal = 0,
            remap = false
    )
    private static LevelStorageSource.LevelStorageAccess artynis$readAdditionalLevelSaveData(
            LevelStorageSource.LevelStorageAccess access
    ) {
        return ArtynisForgeBootstrap.readAdditionalLevelSaveData(access);
    }
}
