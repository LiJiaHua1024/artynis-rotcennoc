package dev.artynis.pilot.insert.mixin;

import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ChatScreen.class)
public abstract class S5ChatScreenInsertMixin extends Screen {
    protected S5ChatScreenInsertMixin(Component title) {
        super(title);
    }

    @Shadow
    public abstract String normalizeChatMessage(String message);

    @Inject(method = "handleChatInput", at = @At("RETURN"), cancellable = true)
    private void pilot$keepOpenedScreen(String message, boolean addToHistory, CallbackInfoReturnable<Boolean> cir) {
        if (!this.normalizeChatMessage(message).isEmpty() && cir.getReturnValueZ()) {
            cir.setReturnValue(this.minecraft != null && this.minecraft.screen == (Object) this);
        }
    }
}
