package io.github.lijiahua1024.rotcennoc.patches.mixin;

import net.fabricmc.fabric.api.block.v1.FabricBlock;
import net.fabricmc.fabric.api.block.v1.FabricBlockState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;

/**
 * Resolves the JVM diamond default-method conflict between Forge's
 * {@code IForgeBlockState#getAppearance} and Fabric API's {@code FabricBlockState#getAppearance}
 * (identical method name and Intermediary descriptor on {@code BlockState}). Delegates to
 * {@code Block#getAppearance}, which dispatches to any Forge or Fabric {@code Block} override and
 * otherwise falls back to {@code BlockAppearanceMixin}'s default returning {@code this}.
 */
@Mixin(BlockState.class)
public abstract class BlockStateAppearanceMixin implements FabricBlockState {
    @Override
    public BlockState getAppearance(
            BlockAndTintGetter renderView,
            BlockPos pos,
            Direction side,
            @Nullable BlockState sourceState,
            @Nullable BlockPos sourcePos
    ) {
        BlockState self = (BlockState) (Object) this;
        return ((FabricBlock) self.getBlock()).getAppearance(self, renderView, pos, side, sourceState, sourcePos);
    }
}
