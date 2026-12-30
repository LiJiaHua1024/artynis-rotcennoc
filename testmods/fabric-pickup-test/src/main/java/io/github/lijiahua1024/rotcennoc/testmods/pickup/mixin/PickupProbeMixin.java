package io.github.lijiahua1024.rotcennoc.testmods.pickup.mixin;

import io.github.lijiahua1024.rotcennoc.testmods.pickup.PickupProbeState;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ItemEntity.class)
abstract class PickupProbeMixin {
    @Unique
    private ItemStack artynis$cache;

    @Shadow
    public abstract ItemStack getItem();

    @Inject(method = "playerTouch", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/item/ItemStack;getCount()I"), cancellable = true)
    private void artynis$prePickup(Player player, CallbackInfo ci) {
        PickupProbeState.preCalls++;
        artynis$cache = this.getItem().copy();
        if (PickupProbeState.cancel) {
            ci.cancel();
        }
    }

    @Inject(method = "playerTouch", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/player/Player;take(Lnet/minecraft/world/entity/Entity;I)V"))
    private void artynis$pickup(Player player, CallbackInfo ci) {
        PickupProbeState.postCalls++;
        if (artynis$cache != null) {
            PickupProbeState.lastCacheCount = artynis$cache.getCount();
        }
        artynis$cache = null;
    }
}
