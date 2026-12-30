package io.github.lijiahua1024.rotcennoc.patches.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.vertex.PoseStack;
import io.github.lijiahua1024.rotcennoc.kernel.KernelConfig;
import io.github.lijiahua1024.rotcennoc.patches.bridge.ClientModConflictBridge;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.ScreenEffectRenderer;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.state.BlockState;
import org.apache.commons.lang3.tuple.Pair;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Handwritten patch for conflict method ScreenEffectRenderer#renderScreenEffect (kept vanilla
 * in conflicts.json so puzzles-lib's BlockState local-store injection applies cleanly):
 * keeps the vanilla call sites and reinserts Forge's block/water/fire overlay events, the
 * ModelData-aware BlockModelShaper.getTexture lookup, and the custom eye-fluid overlay hook.
 * The companion guard for Forge getViewBlockingState (null-safe getOverlayBlock) is kept.
 */
@Mixin(ScreenEffectRenderer.class)
public abstract class ScreenEffectRendererMixin {
    @Shadow(remap = false)
    private static Pair<BlockState, BlockPos> getOverlayBlock(Player player) {
        throw new AssertionError();
    }

    @Inject(method = "getViewBlockingState", at = @At("HEAD"), cancellable = true)
    private static void artynis$nullSafeGetViewBlockingState(Player player, CallbackInfoReturnable<BlockState> cir) {
        Pair<BlockState, BlockPos> overlay = getOverlayBlock(player);
        cir.setReturnValue(overlay != null ? overlay.getLeft() : null);
    }

    @WrapOperation(
            method = "renderScreenEffect",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/renderer/ScreenEffectRenderer;renderTex(Lnet/minecraft/client/renderer/texture/TextureAtlasSprite;Lcom/mojang/blaze3d/vertex/PoseStack;)V"
            )
    )
    private static void artynis$renderBlockOverlay(
            TextureAtlasSprite sprite,
            PoseStack poseStack,
            Operation<Void> original,
            @Local(argsOnly = true) Minecraft minecraft
    ) {
        if (KernelConfig.isEnabled()) {
            Player player = minecraft.player;
            Pair<BlockState, BlockPos> overlay = getOverlayBlock(player);
            if (overlay != null) {
                if (ClientModConflictBridge.renderBlockOverlay(player, poseStack, overlay.getLeft(), overlay.getRight())) {
                    return;
                }
                TextureAtlasSprite texture = ClientModConflictBridge.getBlockModelTexture(
                        minecraft, overlay.getLeft(), overlay.getRight());
                original.call(texture, poseStack);
                return;
            }
        }
        original.call(sprite, poseStack);
    }

    @WrapOperation(
            method = "renderScreenEffect",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/renderer/ScreenEffectRenderer;renderWater(Lnet/minecraft/client/Minecraft;Lcom/mojang/blaze3d/vertex/PoseStack;)V"
            )
    )
    private static void artynis$renderWaterOverlay(
            Minecraft minecraft,
            PoseStack poseStack,
            Operation<Void> original
    ) {
        if (KernelConfig.isEnabled()
                && ClientModConflictBridge.renderWaterOverlay(minecraft.player, poseStack)) {
            return;
        }
        original.call(minecraft, poseStack);
    }

    @WrapOperation(
            method = "renderScreenEffect",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/player/LocalPlayer;isEyeInFluid(Lnet/minecraft/tags/TagKey;)Z"
            )
    )
    private static boolean artynis$renderCustomFluidOverlay(
            LocalPlayer player,
            TagKey<?> tag,
            Operation<Boolean> original,
            @Local(argsOnly = true) Minecraft minecraft,
            @Local(argsOnly = true) PoseStack poseStack
    ) {
        boolean inWater = original.call(player, tag);
        if (!inWater && KernelConfig.isEnabled()) {
            ClientModConflictBridge.renderCustomFluidOverlay(minecraft, player, poseStack);
        }
        return inWater;
    }

    @WrapOperation(
            method = "renderScreenEffect",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/renderer/ScreenEffectRenderer;renderFire(Lnet/minecraft/client/Minecraft;Lcom/mojang/blaze3d/vertex/PoseStack;)V"
            )
    )
    private static void artynis$renderFireOverlay(
            Minecraft minecraft,
            PoseStack poseStack,
            Operation<Void> original
    ) {
        if (KernelConfig.isEnabled()
                && ClientModConflictBridge.renderFireOverlay(minecraft.player, poseStack)) {
            return;
        }
        original.call(minecraft, poseStack);
    }
}
