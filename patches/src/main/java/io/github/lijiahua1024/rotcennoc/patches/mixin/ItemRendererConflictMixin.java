package io.github.lijiahua1024.rotcennoc.patches.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import io.github.lijiahua1024.rotcennoc.kernel.KernelConfig;
import io.github.lijiahua1024.rotcennoc.kernel.bridge.ArtynisFrapiBridge;
import io.github.lijiahua1024.rotcennoc.patches.bridge.ClientModConflictBridge;
import net.minecraft.client.renderer.BlockEntityWithoutLevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.model.ItemTransforms;
import net.minecraft.client.renderer.block.model.ItemTransform;
import net.minecraft.client.renderer.entity.ItemRenderer;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.HalfTransparentBlock;
import net.minecraft.world.level.block.StainedGlassPaneBlock;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Handwritten patch for conflict method ItemRenderer#render (m_115143_): keeps the vanilla
 * ItemTransforms.getTransform call site (MoreCulling), the ItemBlockRenderTypes.getRenderType
 * call site, and the single renderModelLists call site (ModernFix) while applying Forge's
 * handleCameraTransforms, render pass/render type loops and custom item renderer hook.
 */
@Mixin(value = ItemRenderer.class, priority = 900)
public abstract class ItemRendererConflictMixin {
    @Unique private BakedModel artynis$transformedModel;

    @Shadow private static boolean hasAnimatedTexture(ItemStack stack) {
        throw new AssertionError();
    }

    @Shadow private static VertexConsumer getCompassFoilBuffer(
            MultiBufferSource buffer, RenderType renderType, PoseStack.Pose pose) {
        throw new AssertionError();
    }

    @Shadow private static VertexConsumer getCompassFoilBufferDirect(
            MultiBufferSource buffer, RenderType renderType, PoseStack.Pose pose) {
        throw new AssertionError();
    }

    @Shadow private static VertexConsumer getFoilBuffer(
            MultiBufferSource buffer, RenderType renderType, boolean isItem, boolean glint) {
        throw new AssertionError();
    }

    @Shadow private static VertexConsumer getFoilBufferDirect(
            MultiBufferSource buffer, RenderType renderType, boolean noEntity, boolean withGlint) {
        throw new AssertionError();
    }

    @Shadow private void renderModelLists(BakedModel model, ItemStack stack, int light, int overlay,
                                          PoseStack poseStack, VertexConsumer buffer) {
        throw new AssertionError();
    }

    @WrapOperation(
            method = "render(Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/item/ItemDisplayContext;ZLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;IILnet/minecraft/client/resources/model/BakedModel;)V",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/renderer/block/model/ItemTransforms;getTransform(Lnet/minecraft/world/item/ItemDisplayContext;)Lnet/minecraft/client/renderer/block/model/ItemTransform;"
            )
    )
    private ItemTransform artynis$handleCameraTransforms(
            ItemTransforms transforms, ItemDisplayContext displayContext,
            Operation<ItemTransform> original,
            @Local(argsOnly = true) BakedModel model,
            @Local(argsOnly = true) PoseStack poseStack,
            @Local(argsOnly = true) boolean leftHand) {
        if (KernelConfig.isEnabled()) {
            this.artynis$transformedModel = (BakedModel) ClientModConflictBridge.handleCameraTransforms(
                    poseStack, model, displayContext, leftHand);
            return ItemTransform.NO_TRANSFORM;
        }
        return original.call(transforms, displayContext);
    }

    @WrapOperation(
            method = "render(Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/item/ItemDisplayContext;ZLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;IILnet/minecraft/client/resources/model/BakedModel;)V",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/renderer/entity/ItemRenderer;getFoilBufferDirect(Lnet/minecraft/client/renderer/MultiBufferSource;Lnet/minecraft/client/renderer/RenderType;ZZ)Lcom/mojang/blaze3d/vertex/VertexConsumer;"
            )
    )
    private static VertexConsumer artynis$suppressPreludeFoilBufferDirect(
            MultiBufferSource buffer, RenderType renderType, boolean noEntity, boolean withGlint,
            Operation<VertexConsumer> original) {
        if (KernelConfig.isEnabled()) {
            return null;
        }
        return original.call(buffer, renderType, noEntity, withGlint);
    }

    @WrapOperation(
            method = "render(Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/item/ItemDisplayContext;ZLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;IILnet/minecraft/client/resources/model/BakedModel;)V",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/renderer/entity/ItemRenderer;getFoilBuffer(Lnet/minecraft/client/renderer/MultiBufferSource;Lnet/minecraft/client/renderer/RenderType;ZZ)Lcom/mojang/blaze3d/vertex/VertexConsumer;"
            )
    )
    private static VertexConsumer artynis$suppressPreludeFoilBuffer(
            MultiBufferSource buffer, RenderType renderType, boolean isItem, boolean glint,
            Operation<VertexConsumer> original) {
        if (KernelConfig.isEnabled()) {
            return null;
        }
        return original.call(buffer, renderType, isItem, glint);
    }

    @WrapOperation(
            method = "render(Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/item/ItemDisplayContext;ZLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;IILnet/minecraft/client/resources/model/BakedModel;)V",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/renderer/entity/ItemRenderer;getCompassFoilBufferDirect(Lnet/minecraft/client/renderer/MultiBufferSource;Lnet/minecraft/client/renderer/RenderType;Lcom/mojang/blaze3d/vertex/PoseStack$Pose;)Lcom/mojang/blaze3d/vertex/VertexConsumer;"
            )
    )
    private static VertexConsumer artynis$suppressPreludeCompassFoilBufferDirect(
            MultiBufferSource buffer, RenderType renderType, PoseStack.Pose pose,
            Operation<VertexConsumer> original) {
        if (KernelConfig.isEnabled()) {
            return null;
        }
        return original.call(buffer, renderType, pose);
    }

    @WrapOperation(
            method = "render(Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/item/ItemDisplayContext;ZLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;IILnet/minecraft/client/resources/model/BakedModel;)V",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/renderer/entity/ItemRenderer;getCompassFoilBuffer(Lnet/minecraft/client/renderer/MultiBufferSource;Lnet/minecraft/client/renderer/RenderType;Lcom/mojang/blaze3d/vertex/PoseStack$Pose;)Lcom/mojang/blaze3d/vertex/VertexConsumer;"
            )
    )
    private static VertexConsumer artynis$suppressPreludeCompassFoilBuffer(
            MultiBufferSource buffer, RenderType renderType, PoseStack.Pose pose,
            Operation<VertexConsumer> original) {
        if (KernelConfig.isEnabled()) {
            return null;
        }
        return original.call(buffer, renderType, pose);
    }

    @ModifyVariable(
            method = "render(Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/item/ItemDisplayContext;ZLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;IILnet/minecraft/client/resources/model/BakedModel;)V",
            at = @At(
                    value = "INVOKE",
                    target = "Lcom/mojang/blaze3d/vertex/PoseStack;translate(FFF)V",
                    ordinal = 0
            ),
            argsOnly = true,
            index = 8
    )
    private BakedModel artynis$applyTransformedModel(BakedModel original) {
        if (KernelConfig.isEnabled() && this.artynis$transformedModel != null) {
            BakedModel transformed = this.artynis$transformedModel;
            this.artynis$transformedModel = null;
            return transformed;
        }
        return original;
    }

    @Inject(
            method = "render(Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/item/ItemDisplayContext;ZLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;IILnet/minecraft/client/resources/model/BakedModel;)V",
            at = @At(
                    value = "INVOKE",
                    target = "Lcom/mojang/blaze3d/vertex/PoseStack;translate(FFF)V",
                    ordinal = 0,
                    shift = At.Shift.AFTER
            )
    )
    private void artynis$beginItemRenderFrapiBypass(
            ItemStack stack, ItemDisplayContext displayContext, boolean leftHand,
            PoseStack poseStack, MultiBufferSource buffer, int light, int overlay,
            BakedModel model, CallbackInfo ci) {
        if (KernelConfig.isEnabled()) {
            ArtynisFrapiBridge.beginItemRenderVanillaBypass(model);
        }
    }

    @Inject(
            method = "render(Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/item/ItemDisplayContext;ZLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;IILnet/minecraft/client/resources/model/BakedModel;)V",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/resources/model/BakedModel;isCustomRenderer()Z",
                    shift = At.Shift.AFTER
            )
    )
    private void artynis$endItemRenderFrapiBypass(
            ItemStack stack, ItemDisplayContext displayContext, boolean leftHand,
            PoseStack poseStack, MultiBufferSource buffer, int light, int overlay,
            BakedModel model, CallbackInfo ci) {
        if (KernelConfig.isEnabled()) {
            ArtynisFrapiBridge.endItemRenderVanillaBypass(model);
        }
    }

    @WrapOperation(
            method = "render(Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/item/ItemDisplayContext;ZLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;IILnet/minecraft/client/resources/model/BakedModel;)V",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/renderer/entity/ItemRenderer;renderModelLists(Lnet/minecraft/client/resources/model/BakedModel;Lnet/minecraft/world/item/ItemStack;IILcom/mojang/blaze3d/vertex/PoseStack;Lcom/mojang/blaze3d/vertex/VertexConsumer;)V"
            )
    )
    private void artynis$renderPasses(
            ItemRenderer renderer, BakedModel model, ItemStack stack, int light, int overlay,
            PoseStack poseStack, VertexConsumer vertexConsumer, Operation<Void> original,
            @Local(argsOnly = true) ItemDisplayContext displayContext,
            @Local(argsOnly = true) MultiBufferSource buffer) {
        if (!KernelConfig.isEnabled()) {
            original.call(renderer, model, stack, light, overlay, poseStack, vertexConsumer);
            return;
        }
        boolean flag1 = true;
        if (displayContext != ItemDisplayContext.GUI && !displayContext.firstPerson()
                && stack.getItem() instanceof BlockItem blockItem) {
            Block block = blockItem.getBlock();
            flag1 = !(block instanceof HalfTransparentBlock) && !(block instanceof StainedGlassPaneBlock);
        }
        for (Object passObj : ClientModConflictBridge.bakedModelRenderPasses(model, stack, flag1)) {
            BakedModel passModel = (BakedModel) passObj;
            for (Object typeObj : ClientModConflictBridge.bakedModelRenderTypes(passModel, stack, flag1)) {
                RenderType renderType = (RenderType) typeObj;
                VertexConsumer vc;
                if (hasAnimatedTexture(stack) && stack.hasFoil()) {
                    poseStack.pushPose();
                    PoseStack.Pose pose = poseStack.last();
                    if (displayContext == ItemDisplayContext.GUI) {
                        pose.pose().scale(0.5F);
                    } else if (displayContext.firstPerson()) {
                        pose.pose().scale(0.75F);
                    }
                    if (flag1) {
                        vc = getCompassFoilBufferDirect(buffer, renderType, pose);
                    } else {
                        vc = getCompassFoilBuffer(buffer, renderType, pose);
                    }
                    poseStack.popPose();
                } else if (flag1) {
                    vc = getFoilBufferDirect(buffer, renderType, true, stack.hasFoil());
                } else {
                    vc = getFoilBuffer(buffer, renderType, true, stack.hasFoil());
                }
                this.renderModelLists(passModel, stack, light, overlay, poseStack, vc);
            }
        }
    }

    @WrapOperation(
            method = "render(Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/item/ItemDisplayContext;ZLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;IILnet/minecraft/client/resources/model/BakedModel;)V",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/renderer/BlockEntityWithoutLevelRenderer;renderByItem(Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/item/ItemDisplayContext;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;II)V"
            )
    )
    private void artynis$renderCustomItem(
            BlockEntityWithoutLevelRenderer blockEntityRenderer, ItemStack stack,
            ItemDisplayContext displayContext, PoseStack poseStack, MultiBufferSource buffer,
            int light, int overlay, Operation<Void> original) {
        if (KernelConfig.isEnabled()) {
            ClientModConflictBridge.renderCustomItem(stack, displayContext, poseStack, buffer, light, overlay);
            return;
        }
        original.call(blockEntityRenderer, stack, displayContext, poseStack, buffer, light, overlay);
    }
}
