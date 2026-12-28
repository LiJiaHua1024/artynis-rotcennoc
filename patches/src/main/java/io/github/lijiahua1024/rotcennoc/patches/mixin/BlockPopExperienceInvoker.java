package io.github.lijiahua1024.rotcennoc.patches.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/**
 * Invoker for protected {@link Block#popExperience(ServerLevel, BlockPos, int)} used by
 * {@link ServerPlayerGameModeConflictMixin}.
 */
@Mixin(Block.class)
public interface BlockPopExperienceInvoker {
    @Invoker("popExperience")
    void artynis$popExperience(ServerLevel level, BlockPos pos, int amount);
}
