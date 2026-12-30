package io.github.lijiahua1024.rotcennoc.patches.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import io.github.lijiahua1024.rotcennoc.kernel.KernelConfig;
import io.github.lijiahua1024.rotcennoc.patches.bridge.PlayerListBridge;
import net.minecraft.network.Connection;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.PlayerList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.net.SocketAddress;

/**
 * Task 23 playerlist group (PlayerList#m_11261_ / placeNewPlayer) conflict patch:
 * keeps the vanilla body so fzzy-config's @Inject at the first sendPacket call still applies,
 * while adding Forge's DualStackUtils address string, NetworkHooks registry sync packet,
 * OnDatapackSyncEvent post and PlayerLoggedInEvent firing.
 */
@Mixin(value = PlayerList.class, priority = 1500)
public abstract class PlayerListConflictMixin {
    @WrapOperation(
            method = "placeNewPlayer(Lnet/minecraft/network/Connection;Lnet/minecraft/server/level/ServerPlayer;)V",
            at = @At(value = "INVOKE", target = "Ljava/lang/Object;toString()Ljava/lang/String;")
    )
    private String artynis$forgeAddressString(Object address, Operation<String> original) {
        if (!KernelConfig.isEnabled()) {
            return original.call(address);
        }
        return PlayerListBridge.getAddressString((SocketAddress) address);
    }

    @Inject(
            method = "placeNewPlayer(Lnet/minecraft/network/Connection;Lnet/minecraft/server/level/ServerPlayer;)V",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/server/network/ServerGamePacketListenerImpl;<init>(Lnet/minecraft/server/MinecraftServer;Lnet/minecraft/network/Connection;Lnet/minecraft/server/level/ServerPlayer;)V",
                    shift = At.Shift.AFTER
            )
    )
    private void artynis$sendRegistrySync(Connection connection, ServerPlayer player, CallbackInfo ci) {
        if (!KernelConfig.isEnabled()) {
            return;
        }
        PlayerListBridge.sendMCRegistryPackets(connection, "PLAY_TO_CLIENT");
    }

    @Inject(
            method = "placeNewPlayer(Lnet/minecraft/network/Connection;Lnet/minecraft/server/level/ServerPlayer;)V",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/server/network/ServerGamePacketListenerImpl;send(Lnet/minecraft/network/protocol/Packet;)V",
                    ordinal = 4,
                    shift = At.Shift.BEFORE
            )
    )
    private void artynis$postDatapackSync(Connection connection, ServerPlayer player, CallbackInfo ci) {
        if (!KernelConfig.isEnabled()) {
            return;
        }
        PlayerListBridge.postOnDatapackSync((PlayerList) (Object) this, player);
    }

    @Inject(
            method = "placeNewPlayer(Lnet/minecraft/network/Connection;Lnet/minecraft/server/level/ServerPlayer;)V",
            at = @At("TAIL")
    )
    private void artynis$firePlayerLoggedIn(Connection connection, ServerPlayer player, CallbackInfo ci) {
        if (!KernelConfig.isEnabled()) {
            return;
        }
        PlayerListBridge.firePlayerLoggedIn(player);
    }
}
