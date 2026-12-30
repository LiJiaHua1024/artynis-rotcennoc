package io.github.lijiahua1024.rotcennoc.compatfixture.bowguard.mixin;

import net.minecraft.world.item.BowItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.UseAnim;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Compat-judge fixture: a drawn bow raises a guard. Vanilla isBlocking checks
 * getUseAnimation() == BLOCK; Forge checks ItemStack#canPerformAction instead, so on a Forge-patched
 * game this mixin applies without any error and no longer changes blocking.
 */
@Mixin(BowItem.class)
public abstract class BowGuardMixin {
    @Inject(method = "getUseAnimation", at = @At("HEAD"), cancellable = true)
    private void compatFixture$bowsGuard(ItemStack stack, CallbackInfoReturnable<UseAnim> cir) {
        cir.setReturnValue(UseAnim.BLOCK);
    }
}
