package io.github.lijiahua1024.rotcennoc.patches.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.vertex.PoseStack;
import io.github.lijiahua1024.rotcennoc.kernel.KernelConfig;
import io.github.lijiahua1024.rotcennoc.patches.bridge.ClientModConflictBridge;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.tooltip.ClientTooltipComponent;
import net.minecraft.client.gui.screens.inventory.tooltip.ClientTooltipPositioner;
import net.minecraft.client.renderer.MultiBufferSource;
import org.joml.Matrix4f;
import org.joml.Vector2ic;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;

/**
 * Handwritten patch for conflict method GuiGraphics#renderTooltipInternal (m_280497_): keeps the
 * vanilla local variable layout around the Vector2ic positioner call that Iceberg captures and
 * inserts Forge's tooltip Pre/Color events and font/position overrides.
 */
@Mixin(GuiGraphics.class)
public abstract class GuiGraphicsConflictMixin {
    @Shadow public abstract int guiWidth();
    @Shadow public abstract int guiHeight();

    @Unique private Object artynis$tooltipPreEvent;
    @Unique private List<ClientTooltipComponent> artynis$tooltipComponents;

    @Inject(
            method = "renderTooltipInternal(Lnet/minecraft/client/gui/Font;Ljava/util/List;IILnet/minecraft/client/gui/screens/inventory/tooltip/ClientTooltipPositioner;)V",
            at = @At("HEAD"),
            cancellable = true
    )
    private void artynis$onTooltipPre(Font font, List<ClientTooltipComponent> components,
                                      int mouseX, int mouseY, ClientTooltipPositioner positioner, CallbackInfo ci) {
        this.artynis$tooltipPreEvent = null;
        this.artynis$tooltipComponents = components;
        if (KernelConfig.isEnabled() && !components.isEmpty()) {
            Object event = ClientModConflictBridge.onRenderTooltipPre(
                    this, mouseX, mouseY, this.guiWidth(), this.guiHeight(), components, font, positioner);
            this.artynis$tooltipPreEvent = event;
            if (ClientModConflictBridge.tooltipPreCanceled(event)) {
                ci.cancel();
            }
        }
    }

    @WrapOperation(
            method = "renderTooltipInternal(Lnet/minecraft/client/gui/Font;Ljava/util/List;IILnet/minecraft/client/gui/screens/inventory/tooltip/ClientTooltipPositioner;)V",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/gui/screens/inventory/tooltip/ClientTooltipComponent;getWidth(Lnet/minecraft/client/gui/Font;)I"
            )
    )
    private int artynis$tooltipWidth(ClientTooltipComponent component, Font font, Operation<Integer> original) {
        if (KernelConfig.isEnabled() && this.artynis$tooltipPreEvent != null) {
            Font eventFont = (Font) ClientModConflictBridge.tooltipPreFont(this.artynis$tooltipPreEvent);
            return original.call(component, eventFont);
        }
        return original.call(component, font);
    }

    @WrapOperation(
            method = "renderTooltipInternal(Lnet/minecraft/client/gui/Font;Ljava/util/List;IILnet/minecraft/client/gui/screens/inventory/tooltip/ClientTooltipPositioner;)V",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/gui/screens/inventory/tooltip/ClientTooltipPositioner;positionTooltip(IIIIII)Lorg/joml/Vector2ic;"
            )
    )
    private Vector2ic artynis$tooltipPosition(ClientTooltipPositioner positioner, int screenWidth, int screenHeight,
                                              int mouseX, int mouseY, int tooltipWidth, int tooltipHeight,
                                              Operation<Vector2ic> original) {
        if (KernelConfig.isEnabled() && this.artynis$tooltipPreEvent != null) {
            int x = ClientModConflictBridge.tooltipPreX(this.artynis$tooltipPreEvent);
            int y = ClientModConflictBridge.tooltipPreY(this.artynis$tooltipPreEvent);
            return original.call(positioner, screenWidth, screenHeight, x, y, tooltipWidth, tooltipHeight);
        }
        return original.call(positioner, screenWidth, screenHeight, mouseX, mouseY, tooltipWidth, tooltipHeight);
    }

    @WrapOperation(
            method = "renderTooltipInternal(Lnet/minecraft/client/gui/Font;Ljava/util/List;IILnet/minecraft/client/gui/screens/inventory/tooltip/ClientTooltipPositioner;)V",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/gui/screens/inventory/tooltip/TooltipRenderUtil;renderTooltipBackground(Lnet/minecraft/client/gui/GuiGraphics;IIIII)V"
            )
    )
    private void artynis$tooltipBackground(GuiGraphics graphics, int x, int y, int width, int height,
                                           int blitOffset, Operation<Void> original) {
        if (KernelConfig.isEnabled() && this.artynis$tooltipPreEvent != null) {
            ClientModConflictBridge.renderTooltipColorBackground(
                    graphics, x, y, width, height, blitOffset,
                    this.artynis$tooltipPreEvent, this.artynis$tooltipComponents);
            return;
        }
        original.call(graphics, x, y, width, height, blitOffset);
    }

    @WrapOperation(
            method = "renderTooltipInternal(Lnet/minecraft/client/gui/Font;Ljava/util/List;IILnet/minecraft/client/gui/screens/inventory/tooltip/ClientTooltipPositioner;)V",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/gui/screens/inventory/tooltip/ClientTooltipComponent;renderText(Lnet/minecraft/client/gui/Font;IILorg/joml/Matrix4f;Lnet/minecraft/client/renderer/MultiBufferSource$BufferSource;)V"
            )
    )
    private void artynis$tooltipRenderText(ClientTooltipComponent component, Font font, int x, int y,
                                           Matrix4f matrix, MultiBufferSource.BufferSource buffer,
                                           Operation<Void> original) {
        if (KernelConfig.isEnabled() && this.artynis$tooltipPreEvent != null) {
            Font eventFont = (Font) ClientModConflictBridge.tooltipPreFont(this.artynis$tooltipPreEvent);
            original.call(component, eventFont, x, y, matrix, buffer);
            return;
        }
        original.call(component, font, x, y, matrix, buffer);
    }

    @WrapOperation(
            method = "renderTooltipInternal(Lnet/minecraft/client/gui/Font;Ljava/util/List;IILnet/minecraft/client/gui/screens/inventory/tooltip/ClientTooltipPositioner;)V",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/gui/screens/inventory/tooltip/ClientTooltipComponent;renderImage(Lnet/minecraft/client/gui/Font;IILnet/minecraft/client/gui/GuiGraphics;)V"
            )
    )
    private void artynis$tooltipRenderImage(ClientTooltipComponent component, Font font, int x, int y,
                                            GuiGraphics graphics, Operation<Void> original) {
        if (KernelConfig.isEnabled() && this.artynis$tooltipPreEvent != null) {
            Font eventFont = (Font) ClientModConflictBridge.tooltipPreFont(this.artynis$tooltipPreEvent);
            original.call(component, eventFont, x, y, graphics);
            return;
        }
        original.call(component, font, x, y, graphics);
    }
}
