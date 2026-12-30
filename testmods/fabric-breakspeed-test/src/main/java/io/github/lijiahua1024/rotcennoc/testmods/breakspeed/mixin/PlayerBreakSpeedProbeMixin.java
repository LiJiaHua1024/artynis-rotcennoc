package io.github.lijiahua1024.rotcennoc.testmods.breakspeed.mixin;

import io.github.lijiahua1024.rotcennoc.testmods.breakspeed.BreakSpeedProbeState;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.Slice;

@Mixin(Player.class)
abstract class PlayerBreakSpeedProbeMixin {
    @ModifyVariable(
            method = "getDestroySpeed",
            at = @At(value = "LOAD", ordinal = 1),
            ordinal = 0,
            slice = @Slice(from = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/player/Player;onGround()Z"))
    )
    private float artynis$probeBreakSpeed(float destroySpeed, BlockState state) {
        return BreakSpeedProbeState.interrupt ? -1.0F : destroySpeed;
    }
}
