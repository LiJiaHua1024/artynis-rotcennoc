package net.minecraftforge.common.extensions;

import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Player;

public interface IForgeItemStack {
    default boolean onBlockStartBreak(BlockPos pos, Player player) {
        return false;
    }
}
