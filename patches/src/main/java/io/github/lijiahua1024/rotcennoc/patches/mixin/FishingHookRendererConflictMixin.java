package io.github.lijiahua1024.rotcennoc.patches.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import io.github.lijiahua1024.rotcennoc.kernel.KernelConfig;
import io.github.lijiahua1024.rotcennoc.patches.bridge.ClientModConflictBridge;
import net.minecraft.client.renderer.entity.FishingHookRenderer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Handwritten patch for conflict method FishingHookRenderer#render (m_7392_): keeps the vanilla
 * ItemStack.is(Items.FISHING_ROD) call site and local layout Debugify targets, while honoring
 * Forge's ToolActions.FISHING_ROD_CAST action.
 */
@Mixin(value = FishingHookRenderer.class, priority = 900)
public abstract class FishingHookRendererConflictMixin {
    @WrapOperation(
            method = "render(Lnet/minecraft/world/entity/projectile/FishingHook;FFLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;I)V",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/item/ItemStack;is(Lnet/minecraft/world/item/Item;)Z"
            )
    )
    private boolean artynis$canCastFishingRod(ItemStack stack, Item item, Operation<Boolean> original) {
        if (KernelConfig.isEnabled()) {
            return ClientModConflictBridge.canPerformFishingRodCast(stack);
        }
        return original.call(stack, item);
    }
}
