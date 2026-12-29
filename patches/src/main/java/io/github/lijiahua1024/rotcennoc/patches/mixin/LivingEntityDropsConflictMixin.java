package io.github.lijiahua1024.rotcennoc.patches.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import io.github.lijiahua1024.rotcennoc.kernel.KernelConfig;
import io.github.lijiahua1024.rotcennoc.patches.bridge.LivingDropsBridge;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.item.ItemEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.ArrayList;
import java.util.Collection;

/**
 * Task 23 die group (LivingEntity#m_6668_ / dropAllDeathLoot) conflict patch:
 * keeps the vanilla body and both looting-level stores so puzzles-lib's
 * {@code @ModifyVariable(method="dropAllDeathLoot", at=@At("STORE"), ordinal=0)} still applies,
 * while adding Forge's getLootingLevel event, drop capture and LivingDropsEvent gate.
 */
@Mixin(value = LivingEntity.class, priority = 1500)
public abstract class LivingEntityDropsConflictMixin {
    @Shadow
    protected int lastHurtByPlayerTime;

    @Unique
    private int artynis$dropLootingLevel;

    @Inject(method = "dropAllDeathLoot(Lnet/minecraft/world/damagesource/DamageSource;)V", at = @At("HEAD"))
    private void artynis$forgeCaptureDrops(DamageSource source, CallbackInfo ci) {
        if (!KernelConfig.isEnabled()) {
            return;
        }
        LivingDropsBridge.captureDrops((LivingEntity) (Object) this, new ArrayList<>());
    }

    @ModifyExpressionValue(
            method = "dropAllDeathLoot(Lnet/minecraft/world/damagesource/DamageSource;)V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/item/enchantment/EnchantmentHelper;getMobLooting(Lnet/minecraft/world/entity/LivingEntity;)I")
    )
    private int artynis$forgeLootingLevelPlayer(int original, @Local(argsOnly = true) DamageSource source) {
        if (!KernelConfig.isEnabled()) {
            return original;
        }
        LivingEntity self = (LivingEntity) (Object) this;
        return LivingDropsBridge.getLootingLevel(self, source.getEntity(), source);
    }

    @ModifyVariable(
            method = "dropAllDeathLoot(Lnet/minecraft/world/damagesource/DamageSource;)V",
            at = @At("STORE"),
            ordinal = 0
    )
    private int artynis$recordLootingLevelPlayer(int value, DamageSource source) {
        if (KernelConfig.isEnabled()) {
            this.artynis$dropLootingLevel = value;
        }
        return value;
    }

    @ModifyVariable(
            method = "dropAllDeathLoot(Lnet/minecraft/world/damagesource/DamageSource;)V",
            at = @At("STORE"),
            ordinal = 1
    )
    private int artynis$forgeLootingLevelOther(int original, DamageSource source) {
        if (!KernelConfig.isEnabled()) {
            return original;
        }
        LivingEntity self = (LivingEntity) (Object) this;
        int level = LivingDropsBridge.getLootingLevel(self, source.getEntity(), source);
        this.artynis$dropLootingLevel = level;
        return level;
    }

    @Inject(method = "dropAllDeathLoot(Lnet/minecraft/world/damagesource/DamageSource;)V", at = @At("TAIL"))
    private void artynis$forgeLivingDrops(DamageSource source, CallbackInfo ci) {
        if (!KernelConfig.isEnabled()) {
            return;
        }
        LivingEntity self = (LivingEntity) (Object) this;
        Collection<ItemEntity> drops = LivingDropsBridge.captureDrops(self, null);
        if (drops == null) {
            return;
        }
        int looting = this.artynis$dropLootingLevel;
        if (!LivingDropsBridge.onLivingDrops(self, source, drops, looting, this.lastHurtByPlayerTime > 0)) {
            for (ItemEntity drop : drops) {
                self.level().addFreshEntity(drop);
            }
        }
        this.artynis$dropLootingLevel = 0;
    }
}
