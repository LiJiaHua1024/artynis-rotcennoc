package io.github.lijiahua1024.rotcennoc.testmods.reach.mixin.client;

import io.github.lijiahua1024.rotcennoc.testmods.reach.client.SoundProbeState;
import net.minecraft.client.sounds.SoundEngine;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Verifies that the streaming branch's SoundBufferLibrary.getStream invocation inside
 * SoundEngine.play survives. This must be an Inject, not a Redirect replicating
 * fabric-sound-api-v1: two redirects on the same invocation consume each other and the
 * first one applied evicts the instruction, so replicating the redirect breaks fabric-api
 * itself at startup. An injection at the same anchor binds independently of the fabric
 * redirect and disappears the moment the Forge-style method body drops the direct call.
 */
@Mixin(SoundEngine.class)
abstract class SoundEngineProbeMixin {
    @Inject(
            method = "play",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/sounds/SoundBufferLibrary;getStream(Lnet/minecraft/resources/ResourceLocation;Z)Ljava/util/concurrent/CompletableFuture;"
            )
    )
    private void artynis$probeRedirectStream(net.minecraft.client.resources.sounds.SoundInstance instance, CallbackInfo ci) {
        SoundProbeState.STREAM_REDIRECT_INVOKED.incrementAndGet();
    }
}
