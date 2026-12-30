package io.github.lijiahua1024.rotcennoc.compatfixture.ladder.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Compat-judge fixture: every open trapdoor is climbable, with or without a ladder below. Forge calls
 * ForgeHooks.isLivingOnLadder instead of trapdoorUsableAsLadder, so on a Forge-patched game this
 * mixin applies without any error and is never reached.
 */
@Mixin(LivingEntity.class)
public abstract class TrapdoorLadderMixin {
    @Inject(method = "trapdoorUsableAsLadder", at = @At("HEAD"), cancellable = true)
    private void compatFixture$openTrapdoorsAreLadders(BlockPos pos, BlockState state,
                                                       CallbackInfoReturnable<Boolean> cir) {
        if (state.getValue(TrapDoorBlock.OPEN)) {
            cir.setReturnValue(true);
        }
    }
}
