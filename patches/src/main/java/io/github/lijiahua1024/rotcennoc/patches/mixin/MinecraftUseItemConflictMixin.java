package io.github.lijiahua1024.rotcennoc.patches.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import io.github.lijiahua1024.rotcennoc.kernel.KernelConfig;
import io.github.lijiahua1024.rotcennoc.patches.bridge.ClientUseItemBridge;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Options;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.HitResult;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import javax.annotation.Nullable;

/**
 * Handwritten patch for Minecraft#startUseItem (m_91277_): keeps the vanilla body and LVT
 * layout intact (required by fabric-events-interaction-v0 CAPTURE_FAILHARD) while inserting
 * Forge's onClickInput dispatch/cancel, entity/block shouldSwingHand gating, and onEmptyClick.
 */
@Mixin(Minecraft.class)
public abstract class MinecraftUseItemConflictMixin {
    @Shadow
    @Final
    public Options options;

    @Shadow
    @Nullable
    public LocalPlayer player;

    @Shadow
    @Nullable
    public HitResult hitResult;

    @Unique
    @Nullable
    private Object artynis$activeClickInput;

    @Inject(
            method = "startUseItem",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/player/LocalPlayer;getItemInHand(Lnet/minecraft/world/InteractionHand;)Lnet/minecraft/world/item/ItemStack;"
            ),
            cancellable = true
    )
    private void artynis$onUseItemClickInput(CallbackInfo ci, @Local InteractionHand hand) {
        if (!KernelConfig.isEnabled()) {
            this.artynis$activeClickInput = null;
            return;
        }
        Object event = ClientUseItemBridge.onClickInput(1, this.options.keyUse, hand);
        this.artynis$activeClickInput = event;
        if (ClientUseItemBridge.isCanceled(event)) {
            if (ClientUseItemBridge.shouldSwingHand(event) && this.player != null) {
                this.player.swing(hand);
            }
            this.artynis$activeClickInput = null;
            ci.cancel();
        }
    }

    @ModifyExpressionValue(
            method = "startUseItem",
            at = {
                    @At(value = "INVOKE", target = "Lnet/minecraft/world/InteractionResult;shouldSwing()Z", ordinal = 0),
                    @At(value = "INVOKE", target = "Lnet/minecraft/world/InteractionResult;shouldSwing()Z", ordinal = 1)
            }
    )
    private boolean artynis$gateEntityAndBlockSwing(boolean original) {
        if (!KernelConfig.isEnabled() || !original || this.artynis$activeClickInput == null) {
            return original;
        }
        return ClientUseItemBridge.shouldSwingHand(this.artynis$activeClickInput);
    }

    @Inject(
            method = "startUseItem",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/item/ItemStack;isEmpty()Z",
                    ordinal = 1
            )
    )
    private void artynis$onEmptyRightClick(CallbackInfo ci, @Local InteractionHand hand, @Local ItemStack stack) {
        if (!KernelConfig.isEnabled() || this.player == null) {
            return;
        }
        if (stack.isEmpty() && (this.hitResult == null || this.hitResult.getType() == HitResult.Type.MISS)) {
            ClientUseItemBridge.onEmptyClick(this.player, hand);
        }
    }

    @Inject(method = "startUseItem", at = @At("RETURN"))
    private void artynis$clearClickInput(CallbackInfo ci) {
        this.artynis$activeClickInput = null;
    }
}
