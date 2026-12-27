package io.github.lijiahua1024.rotcennoc.patches.mixin;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.dedicated.DedicatedServer;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Companion patch for D16 conflict method net.minecraft.server.Main#main:
 * Vanilla Main#main instantiates the Server Shutdown Thread (Main$1) with (String, DedicatedServer),
 * storing into vanilla's synthetic field, whereas Forge's replaced Main$1#run() reads Forge's added
 * field val$dedicatedserver (MinecraftServer). Copying the server reference in the vanilla constructor
 * keeps Main$1#run() 100% Forge (including LogManager.shutdown()) without a shutdown NPE.
 */
@Mixin(targets = "net.minecraft.server.Main$1")
public abstract class MainShutdownThreadMixin {
    @Mutable
    @Final
    @Shadow(remap = false)
    private MinecraftServer val$dedicatedserver;

    @Inject(
            method = "<init>(Ljava/lang/String;Lnet/minecraft/server/dedicated/DedicatedServer;)V",
            at = @At("TAIL")
    )
    private void artynis$copyDedicatedServerToForgeField(String name, DedicatedServer server, CallbackInfo ci) {
        this.val$dedicatedserver = server;
    }
}
