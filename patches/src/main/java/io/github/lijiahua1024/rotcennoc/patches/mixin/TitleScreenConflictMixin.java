package io.github.lijiahua1024.rotcennoc.patches.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import io.github.lijiahua1024.rotcennoc.kernel.KernelConfig;
import io.github.lijiahua1024.rotcennoc.patches.bridge.ClientModConflictBridge;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.TitleScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Handwritten patch for conflict method TitleScreen#render (m_88315_): keeps the vanilla
 * GuiGraphics.drawString call site that Mod Menu and FancyMenu target, and draws Forge's
 * branding lines / main-menu hook / update indicator around it.
 */
@Mixin(value = TitleScreen.class, priority = 900)
public abstract class TitleScreenConflictMixin {
    @Shadow protected int width;
    @Shadow protected int height;

    @WrapOperation(
            method = "render(Lnet/minecraft/client/gui/GuiGraphics;IIF)V",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/gui/GuiGraphics;drawString(Lnet/minecraft/client/gui/Font;Ljava/lang/String;III)I"
            )
    )
    private int artynis$renderBranding(
            GuiGraphics graphics, Font font, String text, int x, int y, int color,
            Operation<Integer> original) {
        if (KernelConfig.isEnabled()) {
            int alpha = color & 0xFF000000;
            ClientModConflictBridge.renderTitleMainMenu(
                    (TitleScreen) (Object) this, graphics, font,
                    this.width, this.height, alpha);
            ClientModConflictBridge.renderTitleBranding(
                    graphics, font, this.width, this.height, color);
            return 0;
        }
        return original.call(graphics, font, text, x, y, color);
    }

    @Inject(method = "render(Lnet/minecraft/client/gui/GuiGraphics;IIF)V", at = @At("TAIL"))
    private void artynis$renderUpdateIndicator(
            GuiGraphics graphics, int mouseX, int mouseY, float partialTick, CallbackInfo ci) {
        if (KernelConfig.isEnabled()) {
            ClientModConflictBridge.renderTitleUpdateIndicator(this, graphics, mouseX, mouseY, partialTick);
        }
    }
}
