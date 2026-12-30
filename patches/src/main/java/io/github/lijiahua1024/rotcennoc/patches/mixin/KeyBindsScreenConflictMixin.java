package io.github.lijiahua1024.rotcennoc.patches.mixin;

import com.llamalad7.mixinextras.sugar.Local;
import io.github.lijiahua1024.rotcennoc.kernel.KernelConfig;
import io.github.lijiahua1024.rotcennoc.patches.bridge.ClientModConflictBridge;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.gui.screens.controls.KeyBindsScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Handwritten patch for conflict method KeyBindsScreen#m_268771_ (intermediary method_38532,
 * the Reset All button lambda): keeps the vanilla keymapping.setKey(keymapping.getDefaultKey())
 * call site that JEI wraps, and additionally resets the Forge key modifier the way Forge's
 * setToDefault() does.
 */
@Mixin(KeyBindsScreen.class)
public abstract class KeyBindsScreenConflictMixin {
    @Inject(
            method = "method_38532(Lnet/minecraft/class_4185;)V",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/class_304;method_1422(Lnet/minecraft/class_3675$class_306;)V"
            ),
            remap = false
    )
    private void artynis$resetKeyModifier(CallbackInfo ci, @Local KeyMapping keyMapping) {
        if (KernelConfig.isEnabled()) {
            ClientModConflictBridge.resetKeyMappingToDefault(keyMapping);
        }
    }
}
