package io.github.lijiahua1024.rotcennoc.testmods.levelsetblock.mixin;

import io.github.lijiahua1024.rotcennoc.testmods.levelsetblock.LevelSetBlockProbeState;
import net.minecraft.server.level.FullChunkStatus;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

/**
 * Mimics c2me MixinWorld: @ModifyArg at FullChunkStatus.isOrAfter in setBlock.
 */
@Mixin(value = Level.class, priority = 1101)
abstract class LevelC2meProbeMixin {
    @ModifyArg(
            method = "setBlock(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;II)Z",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/server/level/FullChunkStatus;isOrAfter(Lnet/minecraft/server/level/FullChunkStatus;)Z"
            )
    )
    private FullChunkStatus artynis$modifyLeastStatus(FullChunkStatus levelType) {
        LevelSetBlockProbeState.c2meHits++;
        return levelType.ordinal() > FullChunkStatus.FULL.ordinal() ? FullChunkStatus.FULL : levelType;
    }
}
