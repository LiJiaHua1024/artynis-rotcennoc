package io.github.lijiahua1024.rotcennoc.patches.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import io.github.lijiahua1024.rotcennoc.kernel.KernelConfig;
import io.github.lijiahua1024.rotcennoc.patches.bridge.ClientModConflictBridge;
import net.minecraft.client.KeyboardHandler;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Handwritten patch for conflict method KeyboardHandler#keyPress (m_90893_): keeps the vanilla
 * Screen.keyPressed/keyReleased call sites that BetterF3 targets and adds Forge's Pre/Post screen
 * key events plus InputEvent.Key at the end of the matching-window path.
 */
@Mixin(KeyboardHandler.class)
public abstract class KeyboardHandlerConflictMixin {
    @Shadow
    @Final
    private Minecraft minecraft;

    @WrapOperation(
            method = "lambda$keyPress$5(ILnet/minecraft/client/gui/screens/Screen;[ZIII)V",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/gui/screens/Screen;keyPressed(III)Z"
            )
    )
    private boolean artynis$onScreenKeyPressed(
            Screen screen, int keyCode, int scanCode, int modifiers, Operation<Boolean> original) {
        if (KernelConfig.isEnabled()) {
            if (ClientModConflictBridge.onScreenKeyPressedPre(screen, keyCode, scanCode, modifiers)) {
                return true;
            }
            boolean handled = original.call(screen, keyCode, scanCode, modifiers);
            if (!handled) {
                handled = ClientModConflictBridge.onScreenKeyPressedPost(screen, keyCode, scanCode, modifiers);
            }
            return handled;
        }
        return original.call(screen, keyCode, scanCode, modifiers);
    }

    @WrapOperation(
            method = "lambda$keyPress$5(ILnet/minecraft/client/gui/screens/Screen;[ZIII)V",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/gui/screens/Screen;keyReleased(III)Z"
            )
    )
    private boolean artynis$onScreenKeyReleased(
            Screen screen, int keyCode, int scanCode, int modifiers, Operation<Boolean> original) {
        if (KernelConfig.isEnabled()) {
            if (ClientModConflictBridge.onScreenKeyReleasedPre(screen, keyCode, scanCode, modifiers)) {
                return true;
            }
            boolean handled = original.call(screen, keyCode, scanCode, modifiers);
            if (!handled) {
                handled = ClientModConflictBridge.onScreenKeyReleasedPost(screen, keyCode, scanCode, modifiers);
            }
            return handled;
        }
        return original.call(screen, keyCode, scanCode, modifiers);
    }

    @Inject(method = "keyPress(JIIII)V", at = @At("TAIL"))
    private void artynis$onKeyInput(long window, int key, int scanCode, int action, int modifiers, CallbackInfo ci) {
        if (KernelConfig.isEnabled() && window == this.minecraft.getWindow().getWindow()) {
            ClientModConflictBridge.onKeyInput(key, scanCode, action, modifiers);
        }
    }
}
