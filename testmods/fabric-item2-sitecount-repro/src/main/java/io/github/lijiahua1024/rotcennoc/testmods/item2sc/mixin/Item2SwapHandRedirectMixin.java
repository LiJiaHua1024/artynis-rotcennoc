package io.github.lijiahua1024.rotcennoc.testmods.item2sc.mixin;

import io.github.lijiahua1024.rotcennoc.testmods.item2sc.Item2SiteCountState;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(ServerGamePacketListenerImpl.class)
public abstract class Item2SwapHandRedirectMixin {
    @Redirect(
            method = "handlePlayerAction(Lnet/minecraft/network/protocol/game/ServerboundPlayerActionPacket;)V",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/server/level/ServerPlayer;getItemInHand(Lnet/minecraft/world/InteractionHand;)Lnet/minecraft/world/item/ItemStack;"
            )
    )
    private ItemStack artynisItem2$redirectGetItemInHand(ServerPlayer player, InteractionHand hand) {
        if (Item2SiteCountState.ACTIVE.get()) {
            Item2SiteCountState.HITS.incrementAndGet();
            if (hand == InteractionHand.MAIN_HAND) {
                return new ItemStack(Items.DIAMOND_SWORD);
            }
        }
        return player.getItemInHand(hand);
    }
}
