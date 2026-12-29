package io.github.lijiahua1024.rotcennoc.patches.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.vertex.PoseStack;
import io.github.lijiahua1024.rotcennoc.kernel.KernelConfig;
import io.github.lijiahua1024.rotcennoc.patches.bridge.ClientModConflictBridge;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.Model;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.layers.HumanoidArmorLayer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.DyeableLeatherItem;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Optional;
import java.util.function.Consumer;

/**
 * Handwritten patch for conflict method HumanoidArmorLayer#renderArmorPiece (m_117118_): keeps the
 * vanilla local layout (Iris capture at Model.copyPropertiesTo) and the vanilla renderModel call
 * site GeckoLib wraps, while applying Forge's armor model hook, DyeableLeatherItem check,
 * getArmorResource textures, custom-model trim and glint rendering.
 */
@Mixin(value = HumanoidArmorLayer.class, priority = 900)
public abstract class HumanoidArmorLayerConflictMixin {
    @Unique private Model artynis$armorModel;
    @Unique private LivingEntity artynis$armorEntity;
    @Unique private ItemStack artynis$armorStack;
    @Unique private EquipmentSlot artynis$armorSlot;

    @Inject(
            method = "renderArmorPiece(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;Lnet/minecraft/world/entity/LivingEntity;Lnet/minecraft/world/entity/EquipmentSlot;ILnet/minecraft/client/model/HumanoidModel;)V",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/renderer/entity/layers/HumanoidArmorLayer;setPartVisibility(Lnet/minecraft/client/model/HumanoidModel;Lnet/minecraft/world/entity/EquipmentSlot;)V",
                    shift = At.Shift.AFTER
            )
    )
    private void artynis$captureArmorModel(
            PoseStack poseStack, MultiBufferSource buffer, LivingEntity entity, EquipmentSlot slot,
            int packedLight, HumanoidModel<?> model, CallbackInfo ci,
            @Local ItemStack itemStack, @Local ArmorItem armorItem) {
        this.artynis$armorEntity = entity;
        this.artynis$armorStack = itemStack;
        this.artynis$armorSlot = slot;
        this.artynis$armorModel = model;
        if (KernelConfig.isEnabled()) {
            this.artynis$armorModel = (Model) ClientModConflictBridge.getArmorModelHook(
                    this, entity, itemStack, slot, model);
        }
    }

    @ModifyExpressionValue(
            method = "renderArmorPiece(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;Lnet/minecraft/world/entity/LivingEntity;Lnet/minecraft/world/entity/EquipmentSlot;ILnet/minecraft/client/model/HumanoidModel;)V",
            at = @At(value = "INSTANCEOF", target = "Lnet/minecraft/world/item/DyeableArmorItem;")
    )
    private boolean artynis$disableVanillaDyeableBranch(boolean original) {
        return KernelConfig.isEnabled() ? false : original;
    }

    @WrapOperation(
            method = "renderArmorPiece(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;Lnet/minecraft/world/entity/LivingEntity;Lnet/minecraft/world/entity/EquipmentSlot;ILnet/minecraft/client/model/HumanoidModel;)V",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/renderer/entity/layers/HumanoidArmorLayer;renderModel(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;ILnet/minecraft/world/item/ArmorItem;Lnet/minecraft/client/model/HumanoidModel;ZFFFLjava/lang/String;)V"
            )
    )
    private void artynis$renderArmorModel(
            HumanoidArmorLayer<?, ?, ?> layer,
            PoseStack poseStack, MultiBufferSource buffer, int packedLight, ArmorItem armorItem,
            HumanoidModel<?> model, boolean inner, float r, float g, float b, String type,
            Operation<Void> original) {
        if (!KernelConfig.isEnabled()) {
            original.call(layer, poseStack, buffer, packedLight, armorItem, model, inner, r, g, b, type);
            return;
        }
        Model actualModel = this.artynis$armorModel != null ? this.artynis$armorModel : model;
        if (armorItem instanceof DyeableLeatherItem dyeable) {
            int color = dyeable.getColor(this.artynis$armorStack);
            float cr = (float) (color >> 16 & 255) / 255.0F;
            float cg = (float) (color >> 8 & 255) / 255.0F;
            float cb = (float) (color & 255) / 255.0F;
            ResourceLocation base = ClientModConflictBridge.getArmorResource(
                    this, this.artynis$armorEntity, this.artynis$armorStack, this.artynis$armorSlot, null);
            ClientModConflictBridge.renderArmorModel(this, poseStack, buffer, packedLight, armorItem,
                    actualModel, inner, cr, cg, cb, base);
            ResourceLocation overlay = ClientModConflictBridge.getArmorResource(
                    this, this.artynis$armorEntity, this.artynis$armorStack, this.artynis$armorSlot, "overlay");
            ClientModConflictBridge.renderArmorModel(this, poseStack, buffer, packedLight, armorItem,
                    actualModel, inner, 1.0F, 1.0F, 1.0F, overlay);
        } else {
            ResourceLocation texture = ClientModConflictBridge.getArmorResource(
                    this, this.artynis$armorEntity, this.artynis$armorStack, this.artynis$armorSlot, null);
            ClientModConflictBridge.renderArmorModel(this, poseStack, buffer, packedLight, armorItem,
                    actualModel, inner, 1.0F, 1.0F, 1.0F, texture);
        }
    }

    @WrapOperation(
            method = "renderArmorPiece(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;Lnet/minecraft/world/entity/LivingEntity;Lnet/minecraft/world/entity/EquipmentSlot;ILnet/minecraft/client/model/HumanoidModel;)V",
            at = @At(
                    value = "INVOKE",
                    target = "Ljava/util/Optional;ifPresent(Ljava/util/function/Consumer;)V"
            )
    )
    private void artynis$renderArmorTrim(
            Optional<?> optional, Consumer<Object> consumer, Operation<Void> original,
            @Local(argsOnly = true) PoseStack poseStack,
            @Local(argsOnly = true) MultiBufferSource buffer,
            @Local(argsOnly = true) int packedLight,
            @Local ArmorItem armorItem) {
        if (KernelConfig.isEnabled() && optional.isPresent()) {
            Model actualModel = this.artynis$armorModel;
            boolean inner = this.artynis$armorSlot == EquipmentSlot.LEGS;
            ClientModConflictBridge.renderArmorTrim(this, armorItem.getMaterial(), poseStack, buffer,
                    packedLight, (net.minecraft.world.item.armortrim.ArmorTrim) optional.get(), actualModel, inner);
            return;
        }
        original.call(optional, consumer);
    }

    @WrapOperation(
            method = "renderArmorPiece(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;Lnet/minecraft/world/entity/LivingEntity;Lnet/minecraft/world/entity/EquipmentSlot;ILnet/minecraft/client/model/HumanoidModel;)V",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/renderer/entity/layers/HumanoidArmorLayer;renderGlint(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;ILnet/minecraft/client/model/HumanoidModel;)V"
            )
    )
    private void artynis$renderArmorGlint(
            HumanoidArmorLayer<?, ?, ?> layer, PoseStack poseStack, MultiBufferSource buffer,
            int packedLight, HumanoidModel<?> model, Operation<Void> original) {
        if (KernelConfig.isEnabled()) {
            Model actualModel = this.artynis$armorModel != null ? this.artynis$armorModel : model;
            ClientModConflictBridge.renderArmorGlint(this, poseStack, buffer, packedLight, actualModel);
            return;
        }
        original.call(layer, poseStack, buffer, packedLight, model);
    }
}
