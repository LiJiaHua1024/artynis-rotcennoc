package io.github.lijiahua1024.rotcennoc.patches.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import io.github.lijiahua1024.rotcennoc.kernel.KernelConfig;
import io.github.lijiahua1024.rotcennoc.patches.bridge.SoundEngineBridge;
import net.minecraft.client.resources.sounds.Sound;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.AudioStream;
import net.minecraft.client.sounds.SoundBufferLibrary;
import net.minecraft.client.sounds.SoundEngine;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

/**
 * Handwritten patch for SoundEngine#play: keeps the vanilla method body (including the
 * SoundBufferLibrary.getStream call fabric-sound-api-v1 redirects) and inserts Forge's
 * PlaySoundEvent filter, custom SoundInstance.getStream selection, and the two source events.
 */
@Mixin(SoundEngine.class)
public abstract class SoundEngineConflictMixin {
    @Shadow
    @Final
    private SoundBufferLibrary soundBuffers;

    @ModifyVariable(method = "play", at = @At("HEAD"), argsOnly = true)
    private SoundInstance artynis$filterSound(SoundInstance original) {
        if (!KernelConfig.isEnabled()) {
            return original;
        }
        return SoundEngineBridge.playSound((SoundEngine) (Object) this, original);
    }

    @WrapOperation(
            method = "play",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/resources/sounds/SoundInstance;canPlaySound()Z"
            )
    )
    private boolean artynis$guardNullSound(SoundInstance instance, Operation<Boolean> original) {
        if (instance == null) {
            return false;
        }
        return original.call(instance);
    }

    @WrapOperation(
            method = "play",
            at = @At(
                    value = "INVOKE",
                    target = "Ljava/util/concurrent/CompletableFuture;thenAccept(Ljava/util/function/Consumer;)Ljava/util/concurrent/CompletableFuture;",
                    ordinal = 0
            )
    )
    @SuppressWarnings({"rawtypes", "unchecked"})
    private CompletableFuture<Void> artynis$wrapSoundSourceEvent(
            CompletableFuture future,
            Consumer consumer,
            Operation<CompletableFuture<Void>> original,
            @Local(argsOnly = true) SoundInstance soundInstance) {
        if (!KernelConfig.isEnabled()) {
            return original.call(future, consumer);
        }
        SoundEngine engine = (SoundEngine) (Object) this;
        Consumer wrapped = stream -> {
            consumer.accept(stream);
            SoundEngineBridge.postSourceEvent(engine, soundInstance, consumer, false);
        };
        return original.call(future, wrapped);
    }

    @WrapOperation(
            method = "play",
            at = @At(
                    value = "INVOKE",
                    target = "Ljava/util/concurrent/CompletableFuture;thenAccept(Ljava/util/function/Consumer;)Ljava/util/concurrent/CompletableFuture;",
                    ordinal = 1
            )
    )
    @SuppressWarnings({"rawtypes", "unchecked"})
    private CompletableFuture<Void> artynis$wrapStreamingSourceEvent(
            CompletableFuture future,
            Consumer consumer,
            Operation<CompletableFuture<Void>> original,
            @Local(argsOnly = true) SoundInstance soundInstance,
            @Local Sound sound) {
        if (!KernelConfig.isEnabled()) {
            return original.call(future, consumer);
        }
        SoundEngine engine = (SoundEngine) (Object) this;
        CompletableFuture chosen = future;
        if (SoundEngineBridge.hasCustomGetStream(soundInstance)) {
            chosen = SoundEngineBridge.getStream(soundInstance, this.soundBuffers, sound, soundInstance.isLooping());
        }
        Consumer wrapped = stream -> {
            consumer.accept(stream);
            SoundEngineBridge.postSourceEvent(engine, soundInstance, consumer, true);
        };
        return original.call(chosen, wrapped);
    }
}
