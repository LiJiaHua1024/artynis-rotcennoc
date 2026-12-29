package io.github.lijiahua1024.rotcennoc.patches.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import io.github.lijiahua1024.rotcennoc.kernel.KernelConfig;
import io.github.lijiahua1024.rotcennoc.patches.bridge.ClientGameRenderBridge;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

/**
 * Handwritten patch for GameRenderer#render (m_109093_): keeps the vanilla Screen#renderWithTooltip
 * anchor and LVT layout intact for fabric-screen-api-v1 and stackable third-party mixins, while
 * applying ForgeHooksClient.getGuiFarPlane() and ScreenEvent.Render / GUI layer stack semantics.
 */
@Mixin(GameRenderer.class)
public abstract class GameRendererRenderConflictMixin {
    @ModifyArg(
            method = "render",
            at = @At(
                    value = "INVOKE",
                    target = "Lorg/joml/Matrix4f;setOrtho(FFFFFF)Lorg/joml/Matrix4f;",
                    remap = false
            ),
            index = 5
    )
    private float artynis$useForgeGuiFarPlaneOrtho(float originalFarPlane) {
        if (!KernelConfig.isEnabled()) {
            return originalFarPlane;
        }
        return ClientGameRenderBridge.getGuiFarPlane();
    }

    @ModifyArg(
            method = "render",
            at = @At(
                    value = "INVOKE",
                    target = "Lcom/mojang/blaze3d/vertex/PoseStack;translate(FFF)V"
            ),
            index = 2
    )
    private float artynis$useForgeGuiFarPlaneTranslate(float originalZ) {
        if (!KernelConfig.isEnabled()) {
            return originalZ;
        }
        return 1000.0F - ClientGameRenderBridge.getGuiFarPlane();
    }

    @WrapOperation(
            method = "render",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/gui/screens/Screen;renderWithTooltip(Lnet/minecraft/client/gui/GuiGraphics;IIF)V"
            )
    )
    private void artynis$wrapDrawScreen(
            Screen screen,
            GuiGraphics guiGraphics,
            int mouseX,
            int mouseY,
            float partialTick,
            Operation<Void> original
    ) {
        if (!KernelConfig.isEnabled()) {
            original.call(screen, guiGraphics, mouseX, mouseY, partialTick);
            return;
        }
        // ForgeHooksClient.getGuiFarPlane() == 11000F when guiLayers is empty, > 11000F when extra layers exist.
        if (ClientGameRenderBridge.getGuiFarPlane() > 11000.0F) {
            ClientGameRenderBridge.drawScreen(screen, guiGraphics, mouseX, mouseY, partialTick);
            return;
        }
        guiGraphics.pose().pushPose();
        if (!ClientGameRenderBridge.postScreenRenderPre(screen, guiGraphics, mouseX, mouseY, partialTick)) {
            original.call(screen, guiGraphics, mouseX, mouseY, partialTick);
        }
        ClientGameRenderBridge.postScreenRenderPost(screen, guiGraphics, mouseX, mouseY, partialTick);
        guiGraphics.pose().popPose();
    }
}
