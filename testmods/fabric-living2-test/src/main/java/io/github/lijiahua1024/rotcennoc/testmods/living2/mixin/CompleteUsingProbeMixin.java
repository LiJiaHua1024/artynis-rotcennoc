package io.github.lijiahua1024.rotcennoc.testmods.living2.mixin;

import io.github.lijiahua1024.rotcennoc.testmods.living2.Living2ProbeState;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LivingEntity.class)
abstract class CompleteUsingProbeMixin {
    @Shadow
    protected ItemStack useItem;

    @Unique
    private ItemStack artynis$originalUseItem;

    @Inject(
            method = "completeUsingItem",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/item/ItemStack;finishUsingItem(Lnet/minecraft/world/level/Level;Lnet/minecraft/world/entity/LivingEntity;)Lnet/minecraft/world/item/ItemStack;")
    )
    private void artynis$beforeFinish(CallbackInfo ci) {
        Living2ProbeState.completeBeforeCalls++;
        artynis$originalUseItem = this.useItem.copy();
    }

    @ModifyVariable(
            method = "completeUsingItem",
            at = @At(value = "INVOKE_ASSIGN", target = "Lnet/minecraft/world/item/ItemStack;finishUsingItem(Lnet/minecraft/world/level/Level;Lnet/minecraft/world/entity/LivingEntity;)Lnet/minecraft/world/item/ItemStack;"),
            ordinal = 0
    )
    private ItemStack artynis$afterFinishCollective(ItemStack resultStack) {
        Living2ProbeState.completeAssignCalls++;
        Living2ProbeState.completeLastAssigned = resultStack.isEmpty() ? "EMPTY" : resultStack.getItem().toString();
        return resultStack;
    }

    @ModifyVariable(method = "completeUsingItem", at = @At("STORE"), ordinal = 0)
    private ItemStack artynis$afterFinishPuzzles(ItemStack stack) {
        Living2ProbeState.completeStoreCalls++;
        Living2ProbeState.completeLastStored = stack.isEmpty() ? "EMPTY" : stack.getItem().toString();
        return stack;
    }
}
