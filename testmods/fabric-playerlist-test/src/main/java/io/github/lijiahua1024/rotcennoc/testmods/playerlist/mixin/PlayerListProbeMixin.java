package io.github.lijiahua1024.rotcennoc.testmods.playerlist.mixin;

import com.llamalad7.mixinextras.sugar.Local;
import io.github.lijiahua1024.rotcennoc.testmods.playerlist.PlayerListProbeState;
import net.minecraft.network.Connection;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.server.players.PlayerList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Mimics fzzy-config PlayerManagerMixin: @Inject at ServerPlayNetworkHandler.sendPacket
 * ordinal 0 (shift AFTER) in PlayerList.placeNewPlayer, capturing the local listener.
 */
@Mixin(PlayerList.class)
abstract class PlayerListProbeMixin {
    @Inject(
            method = "placeNewPlayer",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/server/network/ServerGamePacketListenerImpl;send(Lnet/minecraft/network/protocol/Packet;)V",
                    ordinal = 0,
                    shift = At.Shift.AFTER
            )
    )
    private void artynis$fzzySync(Connection connection, ServerPlayer player, CallbackInfo ci,
                                  @Local ServerGamePacketListenerImpl listener) {
        PlayerListProbeState.injectCalls++;
        PlayerListProbeState.listenerPresent = listener != null;
    }
}
