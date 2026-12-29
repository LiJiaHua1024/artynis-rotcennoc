package io.github.lijiahua1024.rotcennoc.patches.mixin;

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
 * Priority 500 makes our looting-level modifier run before puzzles-lib's (priority 1000)
 * so puzzles-lib still sees and can adjust the Forge value.
 */
@Mixin(value = LivingEntity.class, priority = 500)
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

    @ModifyVariable(
            method = "dropAllDeathLoot(Lnet/minecraft/world/damagesource/DamageSource;)V",
            at = @At("STORE"),
            ordinal = 0
    )
    private int artynis$forgeLootingLevel(int original, DamageSource source) {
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
