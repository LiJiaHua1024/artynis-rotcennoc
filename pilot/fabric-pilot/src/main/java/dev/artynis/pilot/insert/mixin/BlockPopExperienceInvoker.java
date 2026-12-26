package dev.artynis.pilot.insert.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(Block.class)
public interface BlockPopExperienceInvoker {
    @Invoker("popExperience")
    void pilot$popExperience(ServerLevel level, BlockPos pos, int exp);
}
