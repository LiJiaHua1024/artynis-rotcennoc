package io.github.lijiahua1024.rotcennoc.patches.mixin;

import io.github.lijiahua1024.rotcennoc.kernel.KernelConfig;
import io.github.lijiahua1024.rotcennoc.patches.bridge.ForgeRuntimeBridge;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.ServerPlayerGameMode;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.GameMasterBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Group 4 (ServerPlayerGameMode#m_9280_ / destroyBlock) conflict patch:
 * Leaves vanilla bytecode intact so Fabric {@code fabric-events-interaction-v0}'s
 * {@code CAPTURE_FAILHARD} injectors apply cleanly, while executing the exact Forge block-break
 * flow (BreakEvent, onBlockStartBreak, creative/survival removeBlock, canHarvestBlock, mineBlock
 * before removeBlock, onPlayerDestroyItem, playerDestroy, popExperience) together with Fabric's
 * {@code PlayerBlockBreakEvents.BEFORE}, {@code CANCELED}, and {@code AFTER}.
 */
@Mixin(value = ServerPlayerGameMode.class, priority = 1500)
public abstract class ServerPlayerGameModeConflictMixin {
    @Shadow
    protected ServerLevel level;

    @Shadow
    @Final
    protected ServerPlayer player;

    @Shadow
    private GameType gameModeForPlayer;

    @Shadow
    public abstract boolean isCreative();

    @Inject(
            method = "destroyBlock(Lnet/minecraft/core/BlockPos;)Z",
            at = @At("HEAD"),
            cancellable = true
    )
    private void artynis$destroyBlock(BlockPos pos, CallbackInfoReturnable<Boolean> cir) {
        if (!KernelConfig.isEnabled()) {
            return;
        }
        BlockState blockstate = this.level.getBlockState(pos);
        int exp = ForgeRuntimeBridge.onBlockBreakEvent(this.level, this.gameModeForPlayer, this.player, pos);
        if (exp == -1) {
            cir.setReturnValue(false);
            return;
        }
        BlockEntity blockentity = this.level.getBlockEntity(pos);
        Block block = blockstate.getBlock();
        if (block instanceof GameMasterBlock && !this.player.canUseGameMasterBlocks()) {
            this.level.sendBlockUpdated(pos, blockstate, blockstate, 3);
            cir.setReturnValue(false);
            return;
        }
        if (ForgeRuntimeBridge.onBlockStartBreak(this.player.getMainHandItem(), pos, this.player)) {
            cir.setReturnValue(false);
            return;
        }
        if (this.player.blockActionRestricted(this.level, pos, this.gameModeForPlayer)) {
            cir.setReturnValue(false);
            return;
        }

        boolean fabricAllowed = PlayerBlockBreakEvents.BEFORE.invoker()
                .beforeBlockBreak(this.level, this.player, pos, blockstate, blockentity);
        if (!fabricAllowed) {
            PlayerBlockBreakEvents.CANCELED.invoker()
                    .onBlockBreakCanceled(this.level, this.player, pos, blockstate, blockentity);
            cir.setReturnValue(false);
            return;
        }

        ServerPlayerGameMode self = (ServerPlayerGameMode) (Object) this;
        if (this.isCreative()) {
            boolean removed = ForgeRuntimeBridge.serverPlayerGameModeRemoveBlock(self, pos, false);
            if (removed) {
                PlayerBlockBreakEvents.AFTER.invoker()
                        .afterBlockBreak(this.level, this.player, pos, blockstate, blockentity);
            }
            cir.setReturnValue(true);
            return;
        }

        ItemStack itemstack = this.player.getMainHandItem();
        ItemStack itemstack1 = itemstack.copy();
        boolean canHarvest = ForgeRuntimeBridge.canHarvestBlock(blockstate, this.level, pos, this.player);
        itemstack.mineBlock(this.level, blockstate, pos, this.player);
        if (itemstack.isEmpty() && !itemstack1.isEmpty()) {
            ForgeRuntimeBridge.onPlayerDestroyItem(this.player, itemstack1, InteractionHand.MAIN_HAND);
        }
        boolean removed = ForgeRuntimeBridge.serverPlayerGameModeRemoveBlock(self, pos, canHarvest);
        if (removed) {
            PlayerBlockBreakEvents.AFTER.invoker()
                    .afterBlockBreak(this.level, this.player, pos, blockstate, blockentity);
        }
        if (removed && canHarvest) {
            block.playerDestroy(this.level, this.player, pos, blockstate, blockentity, itemstack1);
        }
        if (removed && exp > 0) {
            ((BlockPopExperienceInvoker) blockstate.getBlock()).artynis$popExperience(this.level, pos, exp);
        }
        cir.setReturnValue(true);
    }
}
