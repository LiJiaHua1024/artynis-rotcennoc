package io.github.lijiahua1024.rotcennoc.testmods.adapt.rules.mixin;

import io.github.lijiahua1024.rotcennoc.testmods.adapt.rules.AdaptRulesState;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.BoneMealItem;
import net.minecraft.world.item.context.UseOnContext;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Triggers Rule 1 (R1_INVOKE_SAME_SITE_RETARGET):
 * Forge replaces BoneMealItem.growCrop(...) with BoneMealItem.applyBonemeal(..., Player) inside BoneMealItem#useOn.
 */
@Mixin(BoneMealItem.class)
public abstract class Rule1BoneMealMixin {
    @Inject(
            method = "useOn",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/item/BoneMealItem;growCrop(Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/level/Level;Lnet/minecraft/core/BlockPos;)Z"
            )
    )
    private void artynisTest$onBoneMealGrowCrop(UseOnContext ctx, CallbackInfoReturnable<InteractionResult> cir) {
        if (AdaptRulesState.ACTIVE.get()) {
            AdaptRulesState.R1_HITS.incrementAndGet();
        }
    }
}
