package io.github.lijiahua1024.rotcennoc.patches.mixin;

import net.fabricmc.fabric.api.block.v1.FabricBlock;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;

/**
 * Resolves the JVM diamond default-method conflict between Forge's {@code IForgeBlock#getAppearance}
 * and Fabric API's {@code FabricBlock#getAppearance} (identical method name and Intermediary
 * descriptor on {@code Block}). Both defaults return {@code state}; declaring the concrete method on
 * {@code Block} prevents {@link IncompatibleClassChangeError} while allowing both Forge and Fabric
 * {@code Block} subclasses to override {@code getAppearance} normally via virtual dispatch.
 */
@Mixin(Block.class)
public abstract class BlockAppearanceMixin implements FabricBlock {
    @Override
    public BlockState getAppearance(
            BlockState state,
            BlockAndTintGetter renderView,
            BlockPos pos,
            Direction side,
            @Nullable BlockState sourceState,
            @Nullable BlockPos sourcePos
    ) {
        return state;
    }
}
