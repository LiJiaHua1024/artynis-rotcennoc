package io.github.lijiahua1024.rotcennoc.patches.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import io.github.lijiahua1024.rotcennoc.kernel.KernelConfig;
import io.github.lijiahua1024.rotcennoc.patches.bridge.MobEffectBridge;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import java.util.Map;

/**
 * Task 23 living2 group (LivingEntity#m_147207_ / addEffect) conflict patch:
 * keeps the vanilla body and both MobEffectInstance stores so puzzles-lib's
 * @ModifyVariable(method="addEffect(...)", at=@At("STORE"), ordinal=1) still applies,
 * while posting Forge's MobEffectEvent.Added right after the old effect lookup.
 */
@Mixin(value = LivingEntity.class, priority = 1500)
public abstract class LivingEntityMobEffectConflictMixin {
    @WrapOperation(
            method = "addEffect(Lnet/minecraft/world/effect/MobEffectInstance;Lnet/minecraft/world/entity/Entity;)Z",
            at = @At(value = "INVOKE", target = "Ljava/util/Map;get(Ljava/lang/Object;)Ljava/lang/Object;")
    )
    @SuppressWarnings({"rawtypes", "unchecked"})
    private Object artynis$forgeMobEffectAdded(Map map, Object key, Operation<Object> original,
                                               @Local(argsOnly = true) MobEffectInstance effectInstance,
                                               @Local(argsOnly = true) Entity source) {
        Object old = original.call(map, key);
        if (KernelConfig.isEnabled()) {
            MobEffectBridge.postAdded((LivingEntity) (Object) this, (MobEffectInstance) old, effectInstance, source);
        }
        return old;
    }
}
