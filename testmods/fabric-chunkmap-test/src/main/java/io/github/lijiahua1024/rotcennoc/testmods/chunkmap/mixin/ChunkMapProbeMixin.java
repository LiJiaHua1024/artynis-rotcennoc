package io.github.lijiahua1024.rotcennoc.testmods.chunkmap.mixin;

import io.github.lijiahua1024.rotcennoc.testmods.chunkmap.ChunkMapProbeState;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.world.level.chunk.ChunkAccess;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;

@Mixin(ChunkMap.class)
abstract class ChunkMapProbeMixin {
    @Overwrite
    private boolean method_17228(ChunkAccess chunk) {
        ChunkMapProbeState.overwriteCalls++;
        ChunkMapProbeState.lastChunkPresent = chunk != null;
        return false;
    }
}
