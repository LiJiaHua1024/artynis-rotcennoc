package net.minecraftforge.common.extensions;

import dev.artynis.pilot.probe.PilotProbeState;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;

public interface IForgeBlockState {
    default boolean canHarvestBlock(BlockGetter level, BlockPos pos, Player player) {
        return player.hasCorrectToolForDrops((BlockState) this);
    }

    default boolean onDestroyedByPlayer(Level level, BlockPos pos, Player player, boolean willHarvest, FluidState fluid) {
        BlockState self = (BlockState) this;
        self.getBlock().playerWillDestroy(level, pos, self, player);
        return level.setBlock(pos, fluid.createLegacyBlock(), level.isClientSide ? 11 : 3);
    }

    default boolean canDropFromExplosion(BlockGetter level, BlockPos pos, Explosion explosion) {
        if (PilotProbeState.s4WatchExplosion != null && PilotProbeState.s4WatchExplosion == explosion) {
            if (PilotProbeState.s4WatchBlockPos == null || PilotProbeState.s4WatchBlockPos.equals(pos)) {
                PilotProbeState.s4CanDropCount++;
            }
        }
        return ((BlockState) this).getBlock().dropFromExplosion(explosion);
    }

    default void onBlockExploded(Level level, BlockPos pos, Explosion explosion) {
        if (PilotProbeState.s4WatchExplosion != null && PilotProbeState.s4WatchExplosion == explosion) {
            if (PilotProbeState.s4WatchBlockPos == null || PilotProbeState.s4WatchBlockPos.equals(pos)) {
                PilotProbeState.s4OnBlockExplodedCount++;
            }
        }
        BlockState self = (BlockState) this;
        level.setBlock(pos, Blocks.AIR.defaultBlockState(), 3);
        self.getBlock().wasExploded(level, pos, explosion);
    }
}
