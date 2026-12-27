package io.github.lijiahua1024.rotcennoc.patches.mixin;

import io.github.lijiahua1024.rotcennoc.kernel.bridge.ArtynisForgeBootstrap;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.pathfinder.BlockPathTypes;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;

/**
 * Coordinates IForgeFluid path-type queries during early Minecraft bootstrap and Fabric mod
 * initialization before Forge's RegisterEvent populates ForgeMod.EMPTY_TYPE/WATER_TYPE/LAVA_TYPE.
 * Once Forge registers vanilla FluidTypes, delegates directly to Fluid#getFluidType() with zero
 * behavioral divergence from real Forge.
 */
@Mixin(Fluid.class)
public abstract class FluidMixin {
    @Nullable
    public BlockPathTypes getBlockPathType(
            FluidState state, BlockGetter level, BlockPos pos, @Nullable Mob mob, boolean canFluidLog
    ) {
        return ArtynisForgeBootstrap.getFluidBlockPathType(
                (Fluid) (Object) this, state, level, pos, mob, canFluidLog
        );
    }

    @Nullable
    public BlockPathTypes getAdjacentBlockPathType(
            FluidState state, BlockGetter level, BlockPos pos, @Nullable Mob mob, BlockPathTypes originalType
    ) {
        return ArtynisForgeBootstrap.getFluidAdjacentBlockPathType(
                (Fluid) (Object) this, state, level, pos, mob, originalType
        );
    }
}
