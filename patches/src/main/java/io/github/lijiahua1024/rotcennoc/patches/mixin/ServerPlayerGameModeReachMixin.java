package io.github.lijiahua1024.rotcennoc.patches.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import io.github.lijiahua1024.rotcennoc.kernel.KernelConfig;
import io.github.lijiahua1024.rotcennoc.patches.bridge.ForgeRuntimeBridge;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.ServerPlayerGameMode;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Keeps the vanilla MAX_INTERACTION_DISTANCE and BlockState.attack anchors intact, while firing
 * Forge's LeftClickBlock event once at the head and applying its cancellation/useBlock result.
 */
@Mixin(ServerPlayerGameMode.class)
public abstract class ServerPlayerGameModeReachMixin {
    @Shadow
    protected ServerPlayer player;

    @Shadow
    public abstract boolean isCreative();

    @Unique
    private Object artynis$leftClickBlockEvent;

    @ModifyExpressionValue(
            method = "handleBlockBreakAction(Lnet/minecraft/core/BlockPos;Lnet/minecraft/network/protocol/game/ServerboundPlayerActionPacket$Action;Lnet/minecraft/core/Direction;II)V",
            at = @At(
                    value = "FIELD",
                    target = "Lnet/minecraft/server/network/ServerGamePacketListenerImpl;MAX_INTERACTION_DISTANCE:D"
            )
    )
    private double artynis$breakReachSquared(double original) {
        if (!KernelConfig.isEnabled()) {
            return original;
        }
        return ForgeRuntimeBridge.scaleBlockReachSquared(original, this.player, 1.5D);
    }

    @Inject(
            method = "handleBlockBreakAction(Lnet/minecraft/core/BlockPos;Lnet/minecraft/network/protocol/game/ServerboundPlayerActionPacket$Action;Lnet/minecraft/core/Direction;II)V",
            at = @At("HEAD"),
            cancellable = true
    )
    private void artynis$fireLeftClickBlock(
            BlockPos pos,
            ServerboundPlayerActionPacket.Action action,
            Direction direction,
            int maxBuildHeight,
            int sequence,
            CallbackInfo ci
    ) {
        if (!KernelConfig.isEnabled()) {
            return;
        }
        Object event = ForgeRuntimeBridge.onLeftClickBlock(this.player, pos, direction, action);
        if (ForgeRuntimeBridge.leftClickEventIsCanceled(event)
                || (!this.isCreative() && ForgeRuntimeBridge.leftClickEventResultIsDeny(event))) {
            this.artynis$leftClickBlockEvent = null;
            ci.cancel();
            return;
        }
        this.artynis$leftClickBlockEvent = event;
    }

    @WrapOperation(
            method = "handleBlockBreakAction(Lnet/minecraft/core/BlockPos;Lnet/minecraft/network/protocol/game/ServerboundPlayerActionPacket$Action;Lnet/minecraft/core/Direction;II)V",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/level/block/state/BlockState;attack(Lnet/minecraft/world/level/Level;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/entity/player/Player;)V"
            )
    )
    private void artynis$applyUseBlockToAttack(
            BlockState blockState,
            Level level,
            BlockPos pos,
            Player player,
            Operation<Void> operation
    ) {
        Object event = this.artynis$leftClickBlockEvent;
        if (!KernelConfig.isEnabled() || event == null || !ForgeRuntimeBridge.leftClickEventUseBlockIsDeny(event)) {
            operation.call(blockState, level, pos, player);
        }
    }

    @Inject(
            method = "handleBlockBreakAction(Lnet/minecraft/core/BlockPos;Lnet/minecraft/network/protocol/game/ServerboundPlayerActionPacket$Action;Lnet/minecraft/core/Direction;II)V",
            at = @At("RETURN")
    )
    private void artynis$clearLeftClickBlockEvent(
            BlockPos pos,
            ServerboundPlayerActionPacket.Action action,
            Direction direction,
            int maxBuildHeight,
            int sequence,
            CallbackInfo ci
    ) {
        this.artynis$leftClickBlockEvent = null;
    }
}
