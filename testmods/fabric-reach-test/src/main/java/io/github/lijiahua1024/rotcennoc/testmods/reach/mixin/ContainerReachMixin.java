package io.github.lijiahua1024.rotcennoc.testmods.reach.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.world.Container;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.spongepowered.asm.mixin.injection.callback.LocalCapture;

@Mixin(Container.class)
interface ContainerReachMixin {
    @Inject(
            method = "stillValidBlockEntity(Lnet/minecraft/world/level/block/entity/BlockEntity;Lnet/minecraft/world/entity/player/Player;I)Z",
            require = 1,
            allow = 1,
            at = @At(shift = At.Shift.BEFORE, value = "INVOKE", target = "Lnet/minecraft/core/BlockPos;getX()I"),
            locals = LocalCapture.CAPTURE_FAILHARD,
            cancellable = true)
    private static void artynis$checkWithinActualReach(
            BlockEntity blockEntity,
            Player player,
            int reachDistance,
            CallbackInfoReturnable<Boolean> cir,
            Level level,
            BlockPos pos) {
        double scaledReach = reachDistance * 2.0D;
        if (player.distanceToSqr(pos.getX() + 0.5D, pos.getY() + 0.5D, pos.getZ() + 0.5D) <= scaledReach * scaledReach) {
            cir.setReturnValue(true);
        }
    }
}
