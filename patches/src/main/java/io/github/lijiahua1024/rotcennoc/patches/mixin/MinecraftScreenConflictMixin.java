package io.github.lijiahua1024.rotcennoc.patches.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;
import io.github.lijiahua1024.rotcennoc.kernel.KernelConfig;
import io.github.lijiahua1024.rotcennoc.patches.bridge.ClientModConflictBridge;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import org.jetbrains.annotations.Nullable;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Handwritten patch for conflict method Minecraft#setScreen (m_91152_): keeps the vanilla field
 * access count on Minecraft.screen that Balm shifts, while adding Forge's clearGuiLayers,
 * ScreenEvent.Opening (cancel/replace), ScreenEvent.Closing and deferred old-screen removal.
 */
@Mixin(value = Minecraft.class, priority = 900)
public abstract class MinecraftScreenConflictMixin {
    @Shadow @Nullable public Screen screen;

    @Unique private Screen artynis$getScreenField() {
        return this.screen;
    }

    @WrapOperation(
            method = "setScreen(Lnet/minecraft/client/gui/screens/Screen;)V",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/gui/screens/Screen;removed()V"
            )
    )
    private void artynis$deferScreenRemoved(Screen screen, Operation<Void> original) {
        if (KernelConfig.isEnabled()) {
            return;
        }
        original.call(screen);
    }

    @Inject(
            method = "setScreen(Lnet/minecraft/client/gui/screens/Screen;)V",
            at = @At(
                    value = "FIELD",
                    target = "Lnet/minecraft/client/Minecraft;screen:Lnet/minecraft/client/gui/screens/Screen;",
                    opcode = Opcodes.PUTFIELD,
                    shift = At.Shift.BEFORE
            ),
            cancellable = true
    )
    private void artynis$handleScreenEvents(
            Screen newScreen, CallbackInfo ci,
            @Local(argsOnly = true, index = 1) LocalRef<Screen> screenRef) {
        if (!KernelConfig.isEnabled()) {
            return;
        }
        ClientModConflictBridge.clearGuiLayers(this);
        Screen old = this.artynis$getScreenField();
        Screen finalScreen = newScreen;
        if (newScreen != null) {
            Object event = ClientModConflictBridge.postScreenOpening(old, newScreen);
            if (ClientModConflictBridge.screenEventCanceled(event)) {
                ci.cancel();
                return;
            }
            finalScreen = (Screen) ClientModConflictBridge.screenOpeningNewScreen(event);
        }
        if (old != null && finalScreen != old) {
            ClientModConflictBridge.postScreenClosing(old);
            old.removed();
        }
        screenRef.set(finalScreen);
    }
}
