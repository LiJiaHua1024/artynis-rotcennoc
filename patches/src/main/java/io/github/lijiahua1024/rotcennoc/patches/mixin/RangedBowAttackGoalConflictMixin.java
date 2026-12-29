package io.github.lijiahua1024.rotcennoc.patches.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import io.github.lijiahua1024.rotcennoc.kernel.KernelConfig;
import io.github.lijiahua1024.rotcennoc.patches.bridge.RangedBowBridge;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.goal.RangedBowAttackGoal;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.item.BowItem;
import net.minecraft.world.item.Item;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Task 23 rangedbow group (RangedBowAttackGoal) conflict patch:
 * keeps the vanilla field descriptor (Monster) and tick body so debugify's @Shadow and
 * @Inject at Monster.lookAt still apply, while using Forge's BowItem predicate for
 * isHoldingBow and getWeaponHoldingHand.
 */
@Mixin(value = RangedBowAttackGoal.class, priority = 1500)
public abstract class RangedBowAttackGoalConflictMixin {
    @WrapOperation(
            method = "isHoldingBow()Z",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/LivingEntity;isHolding(Lnet/minecraft/world/item/Item;)Z"),
            require = 0
    )
    private boolean artynis$isHoldingBowLiving(LivingEntity mob, Item item, Operation<Boolean> original) {
        return artynis$isHoldingBow(mob, item, original);
    }

    @WrapOperation(
            method = "isHoldingBow()Z",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/monster/Monster;isHolding(Lnet/minecraft/world/item/Item;)Z"),
            require = 0
    )
    private boolean artynis$isHoldingBowMonster(Monster mob, Item item, Operation<Boolean> original) {
        return artynis$isHoldingBow(mob, item, original);
    }

    private boolean artynis$isHoldingBow(LivingEntity mob, Item item, Operation<Boolean> original) {
        if (!KernelConfig.isEnabled()) {
            return original.call(mob, item);
        }
        return mob.isHolding(stack -> stack.getItem() instanceof BowItem);
    }

    @WrapOperation(
            method = "tick()V",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/entity/projectile/ProjectileUtil;getWeaponHoldingHand(Lnet/minecraft/world/entity/LivingEntity;Lnet/minecraft/world/item/Item;)Lnet/minecraft/world/InteractionHand;"
            )
    )
    private InteractionHand artynis$weaponHoldingHand(LivingEntity living, Item item, Operation<InteractionHand> original) {
        if (!KernelConfig.isEnabled()) {
            return original.call(living, item);
        }
        return RangedBowBridge.getWeaponHoldingHand(living);
    }
}
