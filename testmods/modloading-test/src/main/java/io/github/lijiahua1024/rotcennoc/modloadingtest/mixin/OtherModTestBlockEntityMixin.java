package io.github.lijiahua1024.rotcennoc.modloadingtest.mixin;

import io.github.lijiahua1024.rotcennoc.modloadingtest.ModLoadingProbeRecorder;
import io.github.lijiahua1024.rotcennoc.testmod.TestBlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Mixin #3 (Criterion 2): injects into another Forge mod's class (rotcennoc_testmod TestBlockEntity#setVanillaVal).
 */
@Mixin(value = TestBlockEntity.class, remap = false)
public abstract class OtherModTestBlockEntityMixin {
    @Inject(method = "setVanillaVal(I)V", at = @At("HEAD"), remap = false)
    private void artynis$onOtherModSetVanillaVal(int value, CallbackInfo ci) {
        ModLoadingProbeRecorder.recordMixinEvent("mixin3_other_mod_setVanillaVal", String.valueOf(value));
    }
}
