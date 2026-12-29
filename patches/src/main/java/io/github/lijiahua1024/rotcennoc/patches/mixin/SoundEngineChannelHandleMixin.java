package io.github.lijiahua1024.rotcennoc.patches.mixin;

import com.llamalad7.mixinextras.sugar.Local;
import io.github.lijiahua1024.rotcennoc.patches.bridge.SoundEngineBridge;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

import java.util.function.Consumer;

/**
 * Wraps SoundEngine.ChannelHandle.execute tasks while a source-event context is active so
 * PlaySoundSourceEvent/PlayStreamingSourceEvent fire immediately after channel.play() in the
 * same executor task, matching Forge ordering before the audio thread can stop the channel.
 */
@Mixin(targets = "net.minecraft.client.sounds.SoundEngine$ChannelHandle")
public abstract class SoundEngineChannelHandleMixin {
    @ModifyVariable(method = "execute", at = @At("HEAD"), argsOnly = true)
    private Consumer<?> artynis$wrapExecute(Consumer<?> original) {
        return SoundEngineBridge.wrapChannelTask(original);
    }
}
