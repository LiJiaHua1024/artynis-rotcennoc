package io.github.lijiahua1024.rotcennoc.patches.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import io.github.lijiahua1024.rotcennoc.kernel.KernelConfig;
import io.github.lijiahua1024.rotcennoc.patches.bridge.CropBridge;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Task 23 crop group (CropBlock#m_52272_ / getGrowthSpeed) conflict patch:
 * keeps the vanilla body so balm's two @ModifyVariable handlers at the BlockState.is(Block)
 * invocation still apply, while evaluating Forge's canSustainPlant and isFertile hooks.
 */
@Mixin(value = CropBlock.class, priority = 1500)
public abstract class CropBlockConflictMixin {
    @WrapOperation(
            method = "getGrowthSpeed(Lnet/minecraft/world/level/block/Block;Lnet/minecraft/world/level/BlockGetter;Lnet/minecraft/core/BlockPos;)F",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/block/state/BlockState;is(Lnet/minecraft/world/level/block/Block;)Z", ordinal = 0)
    )
    private static boolean artynis$forgeCanSustainPlant(BlockState state, Block block, Operation<Boolean> original,
                                                        @Local(argsOnly = true) BlockGetter level,
                                                        @Local(argsOnly = true) Block cropBlock,
                                                        @Local(ordinal = 1) BlockPos blockpos,
                                                        @Local(ordinal = 0) int i,
                                                        @Local(ordinal = 1) int j) {
        if (!KernelConfig.isEnabled()) {
            return original.call(state, block);
        }
        return CropBridge.canSustainPlant(state, level, blockpos.offset(i, 0, j), Direction.UP, cropBlock);
    }

    @WrapOperation(
            method = "getGrowthSpeed(Lnet/minecraft/world/level/block/Block;Lnet/minecraft/world/level/BlockGetter;Lnet/minecraft/core/BlockPos;)F",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/block/state/BlockState;getValue(Lnet/minecraft/world/level/block/state/properties/Property;)Ljava/lang/Comparable;")
    )
    @SuppressWarnings("rawtypes")
    private static Comparable artynis$forgeIsFertile(BlockState state, Property property, Operation<Comparable> original,
                                                     @Local(argsOnly = true) BlockGetter level,
                                                     @Local(ordinal = 1) BlockPos blockpos,
                                                     @Local(ordinal = 0) int i,
                                                     @Local(ordinal = 1) int j) {
        if (!KernelConfig.isEnabled()) {
            return original.call(state, property);
        }
        return CropBridge.isFertile(state, level, blockpos.offset(i, 0, j)) ? 1 : 0;
    }
}
