package io.github.lijiahua1024.rotcennoc.patches.mixin;

import com.mojang.blaze3d.audio.Channel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/** Remaps Channel.play() through the mixin refmap for SoundEngineBridge. */
@Mixin(Channel.class)
public interface ChannelInvoker {
    @Invoker("play")
    void artynis$play();
}
