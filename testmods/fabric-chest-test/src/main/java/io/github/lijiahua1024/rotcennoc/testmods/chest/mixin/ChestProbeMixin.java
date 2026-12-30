package io.github.lijiahua1024.rotcennoc.testmods.chest.mixin;

import io.github.lijiahua1024.rotcennoc.testmods.chest.ChestProbeState;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.entity.RandomizableContainerBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Intrinsic;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Mimics lithium ChestBlockEntityMixin: @Intrinsic @Override setBlockState plus
 * @Inject at RETURN.
 */
@Mixin(ChestBlockEntity.class)
abstract class ChestProbeMixin extends RandomizableContainerBlockEntity {
    protected ChestProbeMixin(BlockEntityType<?> type, BlockPos pos, BlockState state) {
        super(type, pos, state);
    }

    @Intrinsic
    @Override
    public void setBlockState(BlockState state) {
        super.setBlockState(state);
    }

    @Inject(method = "setBlockState(Lnet/minecraft/world/level/block/state/BlockState;)V", at = @At("RETURN"))
    private void artynis$afterSet(BlockState state, CallbackInfo ci) {
        ChestProbeState.afterSetCalls++;
    }
}
