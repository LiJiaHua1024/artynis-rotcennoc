package io.github.lijiahua1024.rotcennoc.patches.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.vertex.VertexConsumer;
import io.github.lijiahua1024.rotcennoc.kernel.KernelConfig;
import io.github.lijiahua1024.rotcennoc.patches.bridge.ClientLiquidRenderBridge;
import net.minecraft.client.renderer.block.LiquidBlockRenderer;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Handwritten stackable patch for LiquidBlockRenderer#tesselate (m_234369_): keeps vanilla
 * anchors intact for fabric-rendering-fluids-v1 FluidRendererMixin, leaves Fabric mod
 * FluidRenderHandlers untouched (D31), and applies Forge fluid sprites, 32-bit ARGB tint
 * color/alpha, and shouldDisplayFluidOverlay for Forge and vanilla fluids.
 */
@Mixin(value = LiquidBlockRenderer.class, priority = 1100)
public abstract class LiquidBlockRendererConflictMixin {
    @Unique
    private final ThreadLocal<Float> artynis$alpha = ThreadLocal.withInitial(() -> 1.0F);

    @Inject(method = "tesselate", at = @At("HEAD"))
    private void artynis$resetAlphaHead(CallbackInfo ci) {
        this.artynis$alpha.set(1.0F);
    }

    @Inject(method = "tesselate", at = @At("RETURN"))
    private void artynis$resetAlphaReturn(CallbackInfo ci) {
        this.artynis$alpha.set(1.0F);
    }

    @ModifyVariable(
            method = "tesselate",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/renderer/block/LiquidBlockRenderer;isNeighborSameFluid(Lnet/minecraft/world/level/material/FluidState;Lnet/minecraft/world/level/material/FluidState;)Z"
            ),
            ordinal = 0
    )
    private TextureAtlasSprite[] artynis$useForgeFluidSprites(
            TextureAtlasSprite[] sprites,
            @Local(argsOnly = true) BlockAndTintGetter level,
            @Local(argsOnly = true) BlockPos pos,
            @Local(argsOnly = true) FluidState fluidState
    ) {
        if (!KernelConfig.isEnabled() || ClientLiquidRenderBridge.hasFabricModFluidHandler(fluidState)) {
            return sprites;
        }
        return ClientLiquidRenderBridge.getFluidSprites(level, pos, fluidState);
    }

    @ModifyVariable(
            method = "tesselate",
            at = @At(
                    value = "CONSTANT",
                    args = "intValue=16",
                    ordinal = 0,
                    shift = At.Shift.BEFORE
            ),
            ordinal = 0
    )
    private int artynis$useForgeTintColor(
            int color,
            @Local(argsOnly = true) BlockAndTintGetter level,
            @Local(argsOnly = true) BlockPos pos,
            @Local(argsOnly = true) FluidState fluidState
    ) {
        if (!KernelConfig.isEnabled() || ClientLiquidRenderBridge.hasFabricModFluidHandler(fluidState)) {
            this.artynis$alpha.set(1.0F);
            return color;
        }
        int forgeColor = ClientLiquidRenderBridge.getTintColor(fluidState, level, pos);
        this.artynis$alpha.set((float) (forgeColor >> 24 & 255) / 255.0F);
        return forgeColor;
    }

    @ModifyVariable(
            method = "tesselate",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/renderer/texture/TextureAtlasSprite;getU(D)F",
                    ordinal = 6
            ),
            index = 63
    )
    private TextureAtlasSprite artynis$useForgeOverlaySprite(
            TextureAtlasSprite sideSprite,
            @Local(argsOnly = true) BlockAndTintGetter level,
            @Local(argsOnly = true) BlockPos pos,
            @Local(argsOnly = true) FluidState fluidState,
            @Local TextureAtlasSprite[] sprites,
            @Local Direction direction
    ) {
        if (!KernelConfig.isEnabled() || ClientLiquidRenderBridge.hasFabricModFluidHandler(fluidState)) {
            return sideSprite;
        }
        if (sprites != null && sprites.length > 2 && sprites[2] != null) {
            BlockPos neighborPos = pos.relative(direction);
            BlockState neighborState = level.getBlockState(neighborPos);
            if (ClientLiquidRenderBridge.shouldDisplayFluidOverlay(neighborState, level, neighborPos, fluidState)) {
                return sprites[2];
            }
        }
        return sprites != null && sprites.length > 1 ? sprites[1] : sideSprite;
    }

    @WrapOperation(
            method = "tesselate",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/renderer/block/LiquidBlockRenderer;vertex(Lcom/mojang/blaze3d/vertex/VertexConsumer;DDDFFFFFI)V"
            )
    )
    private void artynis$emitVertexWithForgeAlpha(
            LiquidBlockRenderer instance,
            VertexConsumer consumer,
            double x,
            double y,
            double z,
            float r,
            float g,
            float b,
            float u,
            float v,
            int light,
            Operation<Void> original
    ) {
        float alpha = this.artynis$alpha.get();
        if (!KernelConfig.isEnabled() || alpha == 1.0F) {
            original.call(instance, consumer, x, y, z, r, g, b, u, v, light);
            return;
        }
        consumer.vertex(x, y, z).color(r, g, b, alpha).uv(u, v).uv2(light).normal(0.0F, 1.0F, 0.0F).endVertex();
    }
}
