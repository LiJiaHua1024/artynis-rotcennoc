package io.github.lijiahua1024.rotcennoc.testmods.fabriccompat.mixin;

import io.github.lijiahua1024.rotcennoc.testmods.fabriccompat.CompatTestState;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.BowItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.UseAnim;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Scenario 2 (skip_injection + code SPI): redirects Item#getUseAnimation inside LivingEntity#isBlocking
 * so BowItem counts as UseAnim.BLOCK on pure Fabric. Forge replaces getUseAnimation with
 * ItemStack#canPerformAction(ToolActions.SHIELD_BLOCK) (signature UseAnim vs boolean), which data
 * retargeting cannot express; the compat adapter uses skip_injection to disable this broken redirect
 * without reverting isBlocking to vanilla and restores bow blocking via CompatClassTransformer + CompatHooks.
 */
@Mixin(LivingEntity.class)
public abstract class CompatSkipIsBlockingMixin {
    @Redirect(
            method = "isBlocking",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/item/Item;getUseAnimation(Lnet/minecraft/world/item/ItemStack;)Lnet/minecraft/world/item/UseAnim;"
            )
    )
    private UseAnim artynisCompatTest$bowCountsAsBlocking(Item item, ItemStack stack) {
        if (CompatTestState.ACTIVE.get() && item instanceof BowItem) {
            return UseAnim.BLOCK;
        }
        return item.getUseAnimation(stack);
    }
}
