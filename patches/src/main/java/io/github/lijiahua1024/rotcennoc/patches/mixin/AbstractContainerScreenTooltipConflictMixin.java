package io.github.lijiahua1024.rotcennoc.patches.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import io.github.lijiahua1024.rotcennoc.kernel.KernelConfig;
import io.github.lijiahua1024.rotcennoc.patches.bridge.ClientModConflictBridge;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.world.inventory.tooltip.TooltipComponent;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import java.util.List;
import java.util.Optional;

/**
 * Handwritten patch for conflict method AbstractContainerScreen#renderTooltip (m_280072_):
 * keeps the vanilla 5-arg GuiGraphics.renderTooltip call site that ShulkerBoxTooltip redirects
 * and MaLiLib injects into, while exposing the hovered ItemStack to Forge tooltip events.
 */
@Mixin(value = AbstractContainerScreen.class, priority = 900)
public abstract class AbstractContainerScreenTooltipConflictMixin {
    @WrapOperation(
            method = "renderTooltip(Lnet/minecraft/client/gui/GuiGraphics;II)V",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/gui/GuiGraphics;renderTooltip(Lnet/minecraft/client/gui/Font;Ljava/util/List;Ljava/util/Optional;II)V"
            )
    )
    private void artynis$renderTooltipWithStack(
            GuiGraphics graphics, Font font, List<net.minecraft.network.chat.Component> components,
            Optional<TooltipComponent> tooltip, int mouseX, int mouseY, Operation<Void> original,
            @Local ItemStack itemStack) {
        if (KernelConfig.isEnabled()) {
            Object previous = ClientModConflictBridge.swapTooltipStack(graphics, itemStack);
            try {
                original.call(graphics, font, components, tooltip, mouseX, mouseY);
            } finally {
                ClientModConflictBridge.swapTooltipStack(graphics, previous);
            }
            return;
        }
        original.call(graphics, font, components, tooltip, mouseX, mouseY);
    }
}
