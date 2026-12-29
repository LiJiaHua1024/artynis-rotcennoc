package io.github.lijiahua1024.rotcennoc.testmods.bow.mixin;

import io.github.lijiahua1024.rotcennoc.testmods.bow.BowProbeState;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BowItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.LocalCapture;

@Mixin(BowItem.class)
abstract class BowProbeMixin {
    @Unique
    private static final ThreadLocal<Integer> artynis$charge = new ThreadLocal<>();

    @Inject(
            method = "releaseUsing",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/item/ItemStack;isEmpty()Z", ordinal = 0, shift = At.Shift.BEFORE),
            cancellable = true,
            locals = LocalCapture.CAPTURE_FAILHARD
    )
    private void artynis$probeArrowLoose(ItemStack stack, Level level, LivingEntity livingEntity, int timeCharged,
                                         CallbackInfo ci, Player player, boolean hasInfiniteAmmo, ItemStack projectileStack) {
        BowProbeState.preIsEmptyCalls++;
        int charge = ((BowItem) (Object) this).getUseDuration(stack) - timeCharged;
        if (BowProbeState.chargeOverride != Integer.MIN_VALUE) {
            artynis$charge.set(BowProbeState.chargeOverride);
        } else {
            artynis$charge.set(charge);
        }
        if (BowProbeState.interrupt) {
            artynis$charge.remove();
            ci.cancel();
        }
    }

    @ModifyVariable(method = "releaseUsing", at = @At("STORE"), ordinal = 1)
    private int artynis$probeChargeStore(int charge) {
        BowProbeState.chargeStores++;
        Integer value = artynis$charge.get();
        artynis$charge.remove();
        return value != null ? value : charge;
    }
}
