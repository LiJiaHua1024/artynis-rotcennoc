package io.github.lijiahua1024.rotcennoc.testmods.reach.mixin.client;

import io.github.lijiahua1024.rotcennoc.testmods.reach.client.SoundProbeState;
import net.minecraft.client.sounds.AudioStream;
import net.minecraft.client.sounds.SoundBufferLibrary;
import net.minecraft.client.sounds.SoundEngine;
import net.minecraft.resources.ResourceLocation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import java.util.concurrent.CompletableFuture;

/**
 * Replicates fabric-sound-api-v1's SoundSystemMixin: redirects the streaming branch's
 * SoundBufferLibrary.getStream invocation inside SoundEngine.play. The redirect only
 * applies while the vanilla invocation anchor survives in the method body.
 */
@Mixin(SoundEngine.class)
abstract class SoundEngineProbeMixin {
    @Redirect(
            method = "play",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/sounds/SoundBufferLibrary;getStream(Lnet/minecraft/resources/ResourceLocation;Z)Ljava/util/concurrent/CompletableFuture;"
            )
    )
    private CompletableFuture<AudioStream> artynis$probeRedirectStream(SoundBufferLibrary library, ResourceLocation id, boolean looping) {
        SoundProbeState.STREAM_REDIRECT_INVOKED.incrementAndGet();
        return library.getStream(id, looping);
    }
}
