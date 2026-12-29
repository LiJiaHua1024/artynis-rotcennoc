package io.github.lijiahua1024.rotcennoc.patches.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import io.github.lijiahua1024.rotcennoc.kernel.KernelConfig;
import io.github.lijiahua1024.rotcennoc.patches.bridge.ForgeRuntimeBridge;
import net.fabricmc.fabric.api.transfer.v1.fluid.FluidVariant;
import net.fabricmc.fabric.api.transfer.v1.fluid.FluidVariantAttributeHandler;
import net.fabricmc.fabric.api.transfer.v1.fluid.FluidVariantAttributes;
import net.minecraft.core.BlockPos;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BucketItem;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.material.Fluid;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Group 4 (BucketItem#m_7718_ / playEmptySound) conflict patch:
 * Lazily hydrates {@code content} from Forge's {@code BucketItem#getFluid()} when constructed via
 * the Forge {@code Supplier<? extends Fluid>} constructor, leaves vanilla {@code STORE index=4}
 * intact so Fabric {@code fabric-transfer-api-v1}'s {@code BucketItemMixin#hookEmptyingSound}
 * runs cleanly, and applies Forge's {@code FluidType#getSound(..., SoundActions.BUCKET_EMPTY)}
 * whenever Fabric {@code FluidVariantAttributes} did not explicitly register a custom empty sound.
 */
@Mixin(value = BucketItem.class, priority = 1500)
public abstract class BucketItemConflictMixin {
    @Shadow
    @Final
    @Mutable
    private Fluid content;

    @Inject(
            method = "playEmptySound(Lnet/minecraft/world/entity/player/Player;Lnet/minecraft/world/level/LevelAccessor;Lnet/minecraft/core/BlockPos;)V",
            at = @At("HEAD")
    )
    private void artynis$hydrateFluidContent(
            @Nullable Player player, LevelAccessor level, BlockPos pos, CallbackInfo ci) {
        if (!KernelConfig.isEnabled()) {
            return;
        }
        if (this.content == null) {
            Fluid fluid = ForgeRuntimeBridge.getBucketFluid((BucketItem) (Object) this);
            if (fluid != null) {
                this.content = fluid;
            }
        }
    }

    @WrapOperation(
            method = "playEmptySound(Lnet/minecraft/world/entity/player/Player;Lnet/minecraft/world/level/LevelAccessor;Lnet/minecraft/core/BlockPos;)V",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/level/LevelAccessor;playSound(Lnet/minecraft/world/entity/player/Player;Lnet/minecraft/core/BlockPos;Lnet/minecraft/sounds/SoundEvent;Lnet/minecraft/sounds/SoundSource;FF)V"
            )
    )
    private void artynis$playEmptySound(
            LevelAccessor level,
            @Nullable Player player,
            BlockPos pos,
            SoundEvent sound,
            SoundSource source,
            float volume,
            float pitch,
            Operation<Void> original) {
        if (KernelConfig.isEnabled() && this.content != null) {
            FluidVariantAttributeHandler handler = FluidVariantAttributes.getHandler(this.content);
            if (handler == null || handler.getEmptySound(FluidVariant.of(this.content)).isEmpty()) {
                SoundEvent forgeSound = ForgeRuntimeBridge.getFluidBucketEmptySound(this.content, player, level, pos);
                if (forgeSound != null) {
                    sound = forgeSound;
                }
            }
        }
        original.call(level, player, pos, sound, source, volume, pitch);
    }
}
