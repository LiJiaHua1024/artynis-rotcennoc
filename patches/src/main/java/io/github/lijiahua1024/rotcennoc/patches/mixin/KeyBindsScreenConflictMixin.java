package io.github.lijiahua1024.rotcennoc.patches.mixin;

import com.llamalad7.mixinextras.sugar.Local;
import io.github.lijiahua1024.rotcennoc.kernel.KernelConfig;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.gui.screens.controls.KeyBindsScreen;
import net.minecraftforge.client.extensions.IForgeKeyMapping;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Handwritten patch for conflict method KeyBindsScreen#m_268771_ (the Reset All button lambda):
 * keeps the vanilla {@code keymapping.setKey(keymapping.getDefaultKey())} call site that JEI
 * wraps, and additionally resets the Forge key modifier the way Forge's {@code setToDefault()}
 * does.
 */
@Mixin(KeyBindsScreen.class)
public abstract class KeyBindsScreenConflictMixin {
    @Inject(
            method = "lambda$init$0(Lnet/minecraft/client/gui/components/Button;)V",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/KeyMapping;setKey(Lcom/mojang/blaze3d/platform/InputConstants$Key;)V"
            )
    )
    private void artynis$resetKeyModifier(CallbackInfo ci, @Local KeyMapping keyMapping) {
        if (KernelConfig.isEnabled()) {
            IForgeKeyMapping mapping = (IForgeKeyMapping) keyMapping;
            mapping.setKeyModifierAndCode(mapping.getDefaultKeyModifier(), keyMapping.getDefaultKey());
        }
    }
}
