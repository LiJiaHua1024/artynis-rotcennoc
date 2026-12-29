package io.github.lijiahua1024.rotcennoc.patches.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import io.github.lijiahua1024.rotcennoc.kernel.KernelConfig;
import io.github.lijiahua1024.rotcennoc.patches.bridge.ForgeRuntimeBridge;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Preserves GameRenderer.pick's vanilla constants and entity/block ray calls while applying
 * Forge's entity-reach search, block-reach cutoff, and entity-reach validation rules.
 */
@Mixin(GameRenderer.class)
public abstract class GameRendererReachMixin {
    @Shadow
    @Final
    private Minecraft minecraft;

    @Unique
    private double artynis$creativeReachScale = 1.0D;

    @Unique
    private boolean artynis$vanillaAttackFlag;

    @ModifyExpressionValue(
            method = "pick(F)V",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/multiplayer/MultiPlayerGameMode;getPickRange()F"
            )
    )
    private float artynis$startWithMaxBlockOrEntityReach(float original) {
        this.artynis$creativeReachScale = 1.0D;
        this.artynis$vanillaAttackFlag = false;
        if (!KernelConfig.isEnabled() || this.minecraft.player == null) {
            return original;
        }
        return (float) Math.max(original, ForgeRuntimeBridge.entityReachValue(this.minecraft.player));
    }

    @ModifyVariable(method = "pick(F)V", at = @At(value = "STORE", ordinal = 1), index = 8)
    private double artynis$preserveCreativeReachAssignment(double original) {
        if (!KernelConfig.isEnabled() || this.minecraft.gameMode == null || this.minecraft.player == null) {
            return original;
        }
        double forgeMaximum = Math.max(
                this.minecraft.gameMode.getPickRange(),
                ForgeRuntimeBridge.entityReachValue(this.minecraft.player));
        this.artynis$creativeReachScale = original / 6.0D;
        return Math.max(original, forgeMaximum);
    }

    @ModifyVariable(method = "pick(F)V", at = @At("STORE"), index = 6)
    private boolean artynis$forgeIgnoresVanillaAttackFlag(boolean original) {
        this.artynis$vanillaAttackFlag = original;
        return KernelConfig.isEnabled() || original;
    }

    @Inject(
            method = "pick(F)V",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/phys/Vec3;distanceToSqr(Lnet/minecraft/world/phys/Vec3;)D",
                    ordinal = 0,
                    shift = At.Shift.AFTER
            )
    )
    private void artynis$convertOutOfReachBlockHitToMiss(float partialTicks, CallbackInfo ci) {
        if (!KernelConfig.isEnabled() || this.minecraft.gameMode == null) {
            return;
        }
        HitResult hit = this.minecraft.hitResult;
        Entity cameraEntity = this.minecraft.getCameraEntity();
        if (hit == null || hit.getType() == HitResult.Type.MISS || cameraEntity == null) {
            return;
        }
        Vec3 eyePos = cameraEntity.getEyePosition(partialTicks);
        double hitDistanceSqr = hit.getLocation().distanceToSqr(eyePos);
        double blockReach = this.minecraft.gameMode.getPickRange();
        if (hitDistanceSqr > blockReach * blockReach) {
            Vec3 hitPos = hit.getLocation();
            this.minecraft.hitResult = BlockHitResult.miss(
                    hitPos,
                    Direction.getNearest(eyePos.x, eyePos.y, eyePos.z),
                    BlockPos.containing(hitPos));
        }
    }

    @ModifyExpressionValue(
            method = "pick(F)V",
            at = @At(value = "CONSTANT", args = "doubleValue=9.0")
    )
    private double artynis$useForgeEntityReachValidation(
            double original,
            @Local(index = 8) double blockOrRayDistanceSqr
    ) {
        if (!KernelConfig.isEnabled() || this.minecraft.player == null) {
            return original;
        }
        if (!this.minecraft.player.isCreative() && !this.artynis$vanillaAttackFlag) {
            return Double.MAX_VALUE;
        }
        double entityReach = ForgeRuntimeBridge.entityReachValue(this.minecraft.player);
        double constantScale = original / 9.0D;
        double creativeScale = this.artynis$creativeReachScale * this.artynis$creativeReachScale;
        double scaledReach = entityReach * Math.sqrt(Math.max(1.0D, Math.max(constantScale, creativeScale)));
        return Math.min(blockOrRayDistanceSqr, scaledReach * scaledReach);
    }
}
