package io.github.lijiahua1024.rotcennoc.compatfixture.t30two.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Checkpoint 1 (removed-call method): open trapdoors are climbable even without a ladder below.
 * Forge's LivingEntity#onClimbable removes the call to trapdoorUsableAsLadder.
 */
@Mixin(LivingEntity.class)
public abstract class TrapdoorLadderMixin {
    @Inject(method = "trapdoorUsableAsLadder", at = @At("HEAD"), cancellable = true)
    private void t30Two$openTrapdoorsAreLadders(BlockPos pos, BlockState state,
                                                CallbackInfoReturnable<Boolean> cir) {
        if (state.getValue(TrapDoorBlock.OPEN)) {
            cir.setReturnValue(true);
        }
    }
}
