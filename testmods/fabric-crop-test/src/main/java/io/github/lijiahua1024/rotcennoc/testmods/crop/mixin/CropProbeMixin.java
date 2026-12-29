package io.github.lijiahua1024.rotcennoc.testmods.crop.mixin;

import io.github.lijiahua1024.rotcennoc.testmods.crop.CropProbeState;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

@Mixin(CropBlock.class)
abstract class CropProbeMixin {
    @Unique
    private static final ThreadLocal<BlockState> artynis$captured = new ThreadLocal<>();

    @ModifyVariable(
            method = "getGrowthSpeed(Lnet/minecraft/world/level/block/Block;Lnet/minecraft/world/level/BlockGetter;Lnet/minecraft/core/BlockPos;)F",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/block/state/BlockState;is(Lnet/minecraft/world/level/block/Block;)Z", ordinal = 0)
    )
    private static BlockState artynis$captureState(BlockState state) {
        CropProbeState.captureCalls++;
        artynis$captured.set(state);
        return state;
    }

    @ModifyVariable(
            method = "getGrowthSpeed(Lnet/minecraft/world/level/block/Block;Lnet/minecraft/world/level/BlockGetter;Lnet/minecraft/core/BlockPos;)F",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/block/state/BlockState;is(Lnet/minecraft/world/level/block/Block;)Z"),
            ordinal = 1
    )
    private static float artynis$modifyGrowth(float g, Block block, BlockGetter level, BlockPos pos) {
        CropProbeState.modifyCalls++;
        BlockState state = artynis$captured.get();
        if (state != null && state.getBlock() instanceof CropProbeState.ProbeBlock probe) {
            if (probe.artynis$sustain()) {
                return probe.artynis$fertile() ? 3.0F : 1.0F;
            }
        }
        return g;
    }
}
