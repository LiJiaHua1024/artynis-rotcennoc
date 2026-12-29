package io.github.lijiahua1024.rotcennoc.patches.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import io.github.lijiahua1024.rotcennoc.kernel.bridge.ArtynisFrapiBridge;
import net.minecraft.client.renderer.BlockEntityWithoutLevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.ItemRenderer;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ItemRenderer.class)
public abstract class ExpItemRendererMixin {
    @Shadow @Final private BlockEntityWithoutLevelRenderer blockEntityRenderer;

    @Inject(
            method = "render",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/renderer/BlockEntityWithoutLevelRenderer;renderByItem(Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/item/ItemDisplayContext;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;II)V"
            ),
            cancellable = true
    )
    private void artynis$expCustomBewlr(
            ItemStack itemStack,
            ItemDisplayContext displayContext,
            boolean leftHand,
            PoseStack poseStack,
            MultiBufferSource buffer,
            int combinedLight,
            int combinedOverlay,
            BakedModel model,
            CallbackInfo ci
    ) {
        if (ArtynisFrapiBridge.renderCustomItemIfNotDefault(
                this.blockEntityRenderer, itemStack, displayContext, poseStack, buffer, combinedLight, combinedOverlay)) {
            poseStack.popPose();
            ci.cancel();
        }
    }
}
