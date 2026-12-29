package io.github.lijiahua1024.rotcennoc.patches.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import io.github.lijiahua1024.rotcennoc.kernel.KernelConfig;
import io.github.lijiahua1024.rotcennoc.patches.bridge.ItemUseFinishBridge;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Task 23 living2 group (LivingEntity#m_8095_ / completeUsingItem) conflict patch:
 * keeps the vanilla body and ItemStack store so collective's and puzzles-lib's injections at
 * ItemStack.finishUsingItem and the following store still apply, while routing the result
 * through Forge's onItemUseFinish (LivingEntityUseItemEvent.Finish).
 */
@Mixin(value = LivingEntity.class, priority = 1500)
public abstract class LivingEntityItemUseConflictMixin {
    @WrapOperation(
            method = "completeUsingItem",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/item/ItemStack;finishUsingItem(Lnet/minecraft/world/level/Level;Lnet/minecraft/world/entity/LivingEntity;)Lnet/minecraft/world/item/ItemStack;")
    )
    private ItemStack artynis$forgeItemUseFinish(ItemStack stack, Level level, LivingEntity entity, Operation<ItemStack> original) {
        if (!KernelConfig.isEnabled()) {
            return original.call(stack, level, entity);
        }
        LivingEntity self = (LivingEntity) (Object) this;
        ItemStack copy = stack.copy();
        ItemStack result = original.call(stack, level, entity);
        return ItemUseFinishBridge.onItemUseFinish(self, copy, self.getUseItemRemainingTicks(), result);
    }
}
