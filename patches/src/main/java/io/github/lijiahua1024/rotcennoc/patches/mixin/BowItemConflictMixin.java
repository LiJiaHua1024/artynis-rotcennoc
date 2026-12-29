package io.github.lijiahua1024.rotcennoc.patches.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import io.github.lijiahua1024.rotcennoc.kernel.KernelConfig;
import io.github.lijiahua1024.rotcennoc.patches.bridge.BowItemBridge;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.item.ArrowItem;
import net.minecraft.world.item.BowItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.LocalCapture;

/**
 * Task 23 bow group (BowItem#m_5551_ / releaseUsing) conflict patch:
 * keeps the vanilla body and locals so puzzles-lib's inject before the first ItemStack.isEmpty()
 * call and its {@code @ModifyVariable(method="releaseUsing", at=@At("STORE"), ordinal=1)}
 * still apply, while adding Forge's ArrowLooseEvent, flag1 isInfinite rule and customArrow hook.
 */
@Mixin(value = BowItem.class, priority = 1500)
public abstract class BowItemConflictMixin {
    @Unique
    private static final ThreadLocal<Integer> artynis$arrowLooseCharge = new ThreadLocal<>();
    @Unique
    private static final ThreadLocal<Object[]> artynis$arrowContext = new ThreadLocal<>();

    @Inject(
            method = "releaseUsing",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/item/ItemStack;isEmpty()Z", ordinal = 0, shift = At.Shift.BEFORE),
            cancellable = true,
            locals = LocalCapture.CAPTURE_FAILHARD
    )
    private void artynis$forgeArrowLoose(ItemStack stack, Level level, LivingEntity livingEntity, int timeCharged,
                                         CallbackInfo ci, Player player, boolean hasInfiniteAmmo, ItemStack projectileStack) {
        artynis$arrowLooseCharge.remove();
        artynis$arrowContext.remove();
        if (!KernelConfig.isEnabled()) {
            return;
        }
        int vanillaCharge = ((BowItem) (Object) this).getUseDuration(stack) - timeCharged;
        int charge = BowItemBridge.onArrowLoose(stack, level, player, vanillaCharge, !projectileStack.isEmpty() || hasInfiniteAmmo);
        if (charge < 0) {
            ci.cancel();
            return;
        }
        if (charge != vanillaCharge) {
            artynis$arrowLooseCharge.set(charge);
        }
        artynis$arrowContext.set(new Object[]{player, projectileStack});
    }

    @ModifyExpressionValue(
            method = "releaseUsing",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/item/BowItem;getPowerForTime(I)F")
    )
    private float artynis$forgeArrowCharge(float original) {
        Integer charge = artynis$arrowLooseCharge.get();
        if (!KernelConfig.isEnabled() || charge == null) {
            return original;
        }
        artynis$arrowLooseCharge.remove();
        return BowItem.getPowerForTime(charge);
    }

    @ModifyExpressionValue(
            method = "releaseUsing",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/item/ItemStack;is(Lnet/minecraft/world/item/Item;)Z")
    )
    private boolean artynis$forgeFlag1(boolean original, @Local(argsOnly = true) ItemStack stack) {
        if (!KernelConfig.isEnabled()) {
            return original;
        }
        Object[] context = artynis$arrowContext.get();
        if (context == null) {
            return original;
        }
        Player player = (Player) context[0];
        ItemStack projectile = (ItemStack) context[1];
        if (player.getAbilities().instabuild) {
            return true;
        }
        if (projectile.getItem() instanceof ArrowItem arrowItem) {
            return BowItemBridge.isInfinite(arrowItem, projectile, stack, player);
        }
        return false;
    }

    @ModifyExpressionValue(
            method = "releaseUsing",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/item/ArrowItem;createArrow(Lnet/minecraft/world/level/Level;Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/entity/player/Player;)Lnet/minecraft/world/entity/projectile/AbstractArrow;")
    )
    private AbstractArrow artynis$forgeCustomArrow(AbstractArrow original) {
        if (!KernelConfig.isEnabled()) {
            return original;
        }
        return BowItemBridge.customArrow((BowItem) (Object) this, original);
    }

    @Inject(method = "releaseUsing", at = @At("RETURN"))
    private void artynis$clearArrowLoose(ItemStack stack, Level level, LivingEntity livingEntity, int timeCharged, CallbackInfo ci) {
        artynis$arrowLooseCharge.remove();
        artynis$arrowContext.remove();
    }
}
