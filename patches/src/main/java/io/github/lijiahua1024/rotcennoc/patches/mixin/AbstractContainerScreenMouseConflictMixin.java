package io.github.lijiahua1024.rotcennoc.patches.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.platform.InputConstants;
import io.github.lijiahua1024.rotcennoc.kernel.KernelConfig;
import io.github.lijiahua1024.rotcennoc.patches.bridge.ClientModConflictBridge;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.world.inventory.Slot;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Handwritten patch for conflict method AbstractContainerScreen#mouseClicked (m_6375_): keeps the
 * vanilla local variable layout (Slot right after Util.getMillis) that owo-lib and Debugify
 * capture, while implementing Forge's isActiveAndMatches pick-item checks and slot drop guard.
 */
@Mixin(AbstractContainerScreen.class)
public abstract class AbstractContainerScreenMouseConflictMixin {
    @WrapOperation(
            method = "mouseClicked(DDI)Z",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/KeyMapping;matchesMouse(I)Z"
            )
    )
    private boolean artynis$pickItemMatches(KeyMapping mapping, int button, Operation<Boolean> original) {
        if (KernelConfig.isEnabled()) {
            return ClientModConflictBridge.keyMappingIsActiveAndMatches(
                    mapping, InputConstants.Type.MOUSE.getOrCreate(button));
        }
        return original.call(mapping, button);
    }

    @WrapOperation(
            method = "mouseClicked(DDI)Z",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/multiplayer/MultiPlayerGameMode;hasInfiniteItems()Z"
            )
    )
    private boolean artynis$hasInfiniteItems(MultiPlayerGameMode gameMode, Operation<Boolean> original) {
        if (KernelConfig.isEnabled()) {
            return true;
        }
        return original.call(gameMode);
    }

    @ModifyExpressionValue(
            method = "mouseClicked(DDI)Z",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/gui/screens/inventory/AbstractContainerScreen;hasClickedOutside(DDIII)Z"
            )
    )
    private boolean artynis$slotOutsideGuard(boolean original, @Local Slot slot) {
        if (KernelConfig.isEnabled() && slot != null) {
            return false;
        }
        return original;
    }
}
