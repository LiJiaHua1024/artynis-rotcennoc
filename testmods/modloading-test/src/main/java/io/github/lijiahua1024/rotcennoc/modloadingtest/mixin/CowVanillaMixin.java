package io.github.lijiahua1024.rotcennoc.modloadingtest.mixin;

import io.github.lijiahua1024.rotcennoc.modloadingtest.ModLoadingProbeRecorder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.world.entity.animal.Cow;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Mixin #1 (Criterion 2): injects into an unmodified vanilla Minecraft method (Cow#getAmbientSound).
 */
@Mixin(Cow.class)
public abstract class CowVanillaMixin {
    @Inject(method = "getAmbientSound", at = @At("RETURN"))
    private void artynis$onCowAmbientSound(CallbackInfoReturnable<SoundEvent> cir) {
        SoundEvent se = cir.getReturnValue();
        String key = se != null && BuiltInRegistries.SOUND_EVENT.getKey(se) != null
                ? BuiltInRegistries.SOUND_EVENT.getKey(se).toString()
                : "null";
        ModLoadingProbeRecorder.recordMixinEvent("mixin1_vanilla_cow_getAmbientSound", key);
    }
}
