package io.github.lijiahua1024.rotcennoc.testmods.misc2.mixin;

import com.llamalad7.mixinextras.sugar.Local;
import io.github.lijiahua1024.rotcennoc.testmods.misc2.Misc2ProbeState;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.function.Predicate;

@Mixin(Player.class)
abstract class GetProjectileProbeMixin {
    @Inject(
            method = "getProjectile",
            at = @At(value = "INVOKE_ASSIGN", target = "Ljava/util/function/Predicate;test(Ljava/lang/Object;)Z", shift = At.Shift.BEFORE),
            cancellable = true
    )
    private void artynis$probeProjectile(ItemStack weaponStack, CallbackInfoReturnable<ItemStack> cir,
                                         @Local(ordinal = 1) ItemStack itemInSlot,
                                         @Local Predicate<ItemStack> supporterArrows) {
        Misc2ProbeState.projectileInjects++;
        Misc2ProbeState.projectileLastSlot = itemInSlot.isEmpty() ? "EMPTY"
                : BuiltInRegistries.ITEM.getKey(itemInSlot.getItem()).toString();
        if (Misc2ProbeState.projectileOverride) {
            cir.setReturnValue(new ItemStack(Items.SPECTRAL_ARROW, 1));
        }
    }
}
