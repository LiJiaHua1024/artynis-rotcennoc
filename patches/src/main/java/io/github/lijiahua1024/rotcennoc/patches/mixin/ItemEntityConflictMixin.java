package io.github.lijiahua1024.rotcennoc.patches.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import io.github.lijiahua1024.rotcennoc.kernel.KernelConfig;
import io.github.lijiahua1024.rotcennoc.patches.bridge.ItemPickupBridge;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Task 23 pickup group (ItemEntity#m_6123_ / playerTouch) conflict patch:
 * keeps the vanilla body and injection anchors so architectury-api's injections at
 * ItemStack.getCount() and Player.take(Entity, int) still apply, while adding Forge's
 * pickup delay early return, EntityItemPickupEvent gate and ItemPickupEvent notification.
 */
@Mixin(value = ItemEntity.class, priority = 1500)
public abstract class ItemEntityConflictMixin {
    @Shadow
    private int pickupDelay;

    @Unique
    private int artynis$pickupHook;
    @Unique
    private int artynis$pickupCount;
    @Unique
    private ItemStack artynis$pickupCopy = ItemStack.EMPTY;
    @Unique
    private ItemStack artynis$pickupStack = ItemStack.EMPTY;
    @Unique
    private Player artynis$pickupPlayer;
    @Unique
    private boolean artynis$pickupPending;

    @Inject(method = "playerTouch", at = @At("HEAD"), cancellable = true)
    private void artynis$forgePickupStart(Player player, CallbackInfo ci) {
        if (!KernelConfig.isEnabled()) {
            return;
        }
        ItemEntity self = (ItemEntity) (Object) this;
        if (self.level().isClientSide) {
            return;
        }
        if (this.pickupDelay > 0) {
            ci.cancel();
            return;
        }
        ItemStack itemstack = self.getItem();
        this.artynis$pickupCount = itemstack.getCount();
        int hook = ItemPickupBridge.onItemPickup(self, player);
        if (hook < 0) {
            ci.cancel();
            return;
        }
        this.artynis$pickupHook = hook;
        this.artynis$pickupCopy = itemstack.copy();
        this.artynis$pickupStack = itemstack;
        this.artynis$pickupPlayer = player;
        this.artynis$pickupPending = true;
    }

    @WrapOperation(
            method = "playerTouch",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/player/Inventory;add(Lnet/minecraft/world/item/ItemStack;)Z")
    )
    private boolean artynis$forgePickupGate(Inventory inventory, ItemStack stack, Operation<Boolean> original) {
        if (!KernelConfig.isEnabled()) {
            return original.call(inventory, stack);
        }
        if (this.artynis$pickupHook == 1 || this.artynis$pickupCount <= 0) {
            return true;
        }
        return original.call(inventory, stack);
    }

    @ModifyVariable(
            method = "playerTouch",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/player/Player;take(Lnet/minecraft/world/entity/Entity;I)V"),
            ordinal = 0
    )
    private int artynis$forgePickupCount(int original) {
        if (!KernelConfig.isEnabled() || !this.artynis$pickupPending) {
            return original;
        }
        ItemStack copy = this.artynis$pickupCopy;
        int picked = copy.getCount() - this.artynis$pickupStack.getCount();
        copy.setCount(picked);
        ItemPickupBridge.firePlayerItemPickupEvent(this.artynis$pickupPlayer, (ItemEntity) (Object) this, copy);
        this.artynis$pickupCopy = ItemStack.EMPTY;
        this.artynis$pickupPending = false;
        return picked;
    }

    @Inject(method = "playerTouch", at = @At("RETURN"))
    private void artynis$clearPickup(Player player, CallbackInfo ci) {
        this.artynis$pickupHook = 0;
        this.artynis$pickupCount = 0;
        this.artynis$pickupCopy = ItemStack.EMPTY;
        this.artynis$pickupStack = ItemStack.EMPTY;
        this.artynis$pickupPlayer = null;
        this.artynis$pickupPending = false;
    }
}
