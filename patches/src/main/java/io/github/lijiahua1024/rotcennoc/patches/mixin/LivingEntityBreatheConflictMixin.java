package io.github.lijiahua1024.rotcennoc.patches.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import io.github.lijiahua1024.rotcennoc.kernel.KernelConfig;
import io.github.lijiahua1024.rotcennoc.patches.bridge.LivingBreatheBridge;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.tags.TagKey;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.material.Fluid;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Task 23 breathe group (LivingEntity#m_6075_ / baseTick) conflict patch:
 * keeps the vanilla breathing block bytecode (including the Level.addParticle call that
 * debugify's @ModifyArg targets) while applying Forge's LivingBreatheEvent / LivingDrownEvent
 * semantics through the bridge.
 */
@Mixin(value = LivingEntity.class, priority = 1500)
public abstract class LivingEntityBreatheConflictMixin {
    @Shadow
    protected abstract int decreaseAirSupply(int airSupply);

    @Shadow
    protected abstract int increaseAirSupply(int airSupply);

    @Inject(
            method = "baseTick()V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Entity;isEyeInFluid(Lnet/minecraft/tags/TagKey;)Z"),
            require = 0
    )
    private void artynis$onLivingBreatheEntity(CallbackInfo ci) {
        artynis$onLivingBreathe();
    }

    @Inject(
            method = "baseTick()V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/LivingEntity;isEyeInFluid(Lnet/minecraft/tags/TagKey;)Z"),
            require = 0
    )
    private void artynis$onLivingBreatheLiving(CallbackInfo ci) {
        artynis$onLivingBreathe();
    }

    private void artynis$onLivingBreathe() {
        if (!KernelConfig.isEnabled()) {
            return;
        }
        LivingEntity self = (LivingEntity) (Object) this;
        int airSupply = self.getAirSupply();
        int consume = airSupply - this.decreaseAirSupply(airSupply);
        int refill = this.increaseAirSupply(airSupply) - airSupply;
        LivingBreatheBridge.onLivingBreathe(self, consume, refill);
    }

    @WrapOperation(
            method = "baseTick()V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Entity;isEyeInFluid(Lnet/minecraft/tags/TagKey;)Z"),
            require = 0
    )
    private boolean artynis$enterDrownBlockEntity(LivingEntity self, TagKey<Fluid> tag, Operation<Boolean> original) {
        return artynis$enterDrownBlock(self, tag, original);
    }

    @WrapOperation(
            method = "baseTick()V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/LivingEntity;isEyeInFluid(Lnet/minecraft/tags/TagKey;)Z"),
            require = 0
    )
    private boolean artynis$enterDrownBlockLiving(LivingEntity self, TagKey<Fluid> tag, Operation<Boolean> original) {
        return artynis$enterDrownBlock(self, tag, original);
    }

    private boolean artynis$enterDrownBlock(LivingEntity self, TagKey<Fluid> tag, Operation<Boolean> original) {
        if (!KernelConfig.isEnabled()) {
            return original.call(self, tag);
        }
        return LivingBreatheBridge.shouldEnterDrownBlock(self);
    }

    @WrapOperation(
            method = "baseTick()V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/LivingEntity;decreaseAirSupply(I)I")
    )
    private int artynis$decreaseAirSupply(LivingEntity self, int airSupply, Operation<Integer> original) {
        if (!KernelConfig.isEnabled()) {
            return original.call(self, airSupply);
        }
        return -20;
    }

    @WrapOperation(
            method = "baseTick()V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/LivingEntity;increaseAirSupply(I)I")
    )
    private int artynis$increaseAirSupply(LivingEntity self, int airSupply, Operation<Integer> original) {
        if (!KernelConfig.isEnabled()) {
            return original.call(self, airSupply);
        }
        return self.getAirSupply();
    }

    @WrapOperation(
            method = "baseTick()V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Entity;setAirSupply(I)V"),
            require = 0
    )
    private void artynis$setAirSupplyEntity(LivingEntity self, int airSupply, Operation<Void> original) {
        artynis$setAirSupply(self, airSupply, original);
    }

    @WrapOperation(
            method = "baseTick()V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/LivingEntity;setAirSupply(I)V"),
            require = 0
    )
    private void artynis$setAirSupplyLiving(LivingEntity self, int airSupply, Operation<Void> original) {
        artynis$setAirSupply(self, airSupply, original);
    }

    private void artynis$setAirSupply(LivingEntity self, int airSupply, Operation<Void> original) {
        if (!KernelConfig.isEnabled() || LivingBreatheBridge.shouldEnterDrownBlock(self)) {
            original.call(self, airSupply);
        }
    }

    @WrapOperation(
            method = "baseTick()V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/Level;addParticle(Lnet/minecraft/core/particles/ParticleOptions;DDDDDD)V")
    )
    private void artynis$bubbleParticle(Level level, ParticleOptions particle, double x, double y, double z,
                                        double dx, double dy, double dz, Operation<Void> original) {
        if (!KernelConfig.isEnabled()) {
            original.call(level, particle, x, y, z, dx, dy, dz);
            return;
        }
        if (LivingBreatheBridge.allowBubbleParticle()) {
            original.call(level, particle, x, y, z, dx, dy, dz);
        }
    }

    @WrapOperation(
            method = "baseTick()V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/LivingEntity;hurt(Lnet/minecraft/world/damagesource/DamageSource;F)Z")
    )
    private boolean artynis$hurt(LivingEntity self, DamageSource source, float amount, Operation<Boolean> original) {
        if (!KernelConfig.isEnabled()) {
            return original.call(self, source, amount);
        }
        if (source.is(DamageTypes.DROWN)) {
            float damage = LivingBreatheBridge.consumeDrownDamage(self);
            if (damage <= 0.0F) {
                return false;
            }
            return original.call(self, source, damage);
        }
        return original.call(self, source, amount);
    }

    @WrapOperation(
            method = "baseTick()V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Entity;isInWaterRainOrBubble()Z"),
            require = 0
    )
    private boolean artynis$extinguishFluidEntity(LivingEntity self, Operation<Boolean> original) {
        return artynis$extinguishFluid(self, original);
    }

    @WrapOperation(
            method = "baseTick()V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/LivingEntity;isInWaterRainOrBubble()Z"),
            require = 0
    )
    private boolean artynis$extinguishFluidLiving(LivingEntity self, Operation<Boolean> original) {
        return artynis$extinguishFluid(self, original);
    }

    private boolean artynis$extinguishFluid(LivingEntity self, Operation<Boolean> original) {
        boolean vanilla = original.call(self);
        if (!KernelConfig.isEnabled()) {
            return vanilla;
        }
        return vanilla || LivingBreatheBridge.canFluidExtinguish(self);
    }
}
