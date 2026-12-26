package dev.artynis.pilot.insert.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.ServerPlayerGameMode;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.common.ForgeHooks;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ServerPlayerGameMode.class)
public abstract class S2ServerPlayerGameModeInsertMixin {
    @Shadow protected ServerLevel level;
    @Shadow protected ServerPlayer player;
    @Shadow private GameType gameModeForPlayer;
    @Shadow public abstract boolean isCreative();

    @Unique private int pilot$exp;
    @Unique private boolean pilot$removed;
    @Unique private BlockState pilot$brokenState;

    @Inject(method = "destroyBlock", at = @At("HEAD"), cancellable = true)
    private void pilot$onBlockBreakStart(BlockPos pos, CallbackInfoReturnable<Boolean> cir) {
        this.pilot$removed = false;
        this.pilot$brokenState = this.level.getBlockState(pos);
        int exp = ForgeHooks.onBlockBreakEvent(this.level, this.gameModeForPlayer, this.player, pos);
        this.pilot$exp = exp;
        if (exp == -1) {
            cir.setReturnValue(false);
        }
    }

    @Inject(
            method = "destroyBlock",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/level/block/Block;destroy(Lnet/minecraft/world/level/LevelAccessor;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;)V"
            )
    )
    private void pilot$markRemoved(BlockPos pos, CallbackInfoReturnable<Boolean> cir) {
        this.pilot$removed = true;
    }

    @Inject(method = "destroyBlock", at = @At("RETURN"))
    private void pilot$dropForgeExp(BlockPos pos, CallbackInfoReturnable<Boolean> cir) {
        if (cir.getReturnValueZ() && !this.isCreative() && this.pilot$removed && this.pilot$exp > 0 && this.pilot$brokenState != null) {
            ((BlockPopExperienceInvoker) this.pilot$brokenState.getBlock()).pilot$popExperience(this.level, pos, this.pilot$exp);
        }
    }
}
