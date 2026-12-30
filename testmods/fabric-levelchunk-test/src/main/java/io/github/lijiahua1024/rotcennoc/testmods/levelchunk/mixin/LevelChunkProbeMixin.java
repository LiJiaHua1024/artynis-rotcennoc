package io.github.lijiahua1024.rotcennoc.testmods.levelchunk.mixin;

import io.github.lijiahua1024.rotcennoc.testmods.levelchunk.LevelChunkProbeState;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.ChunkStatus;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;

/**
 * Mimics lithium WorldMixin: @Overwrite Level.getChunk(int, int).
 */
@Mixin(Level.class)
abstract class LevelChunkProbeMixin {
    @Overwrite
    public LevelChunk getChunk(int x, int z) {
        LevelChunkProbeState.overwriteCalls++;
        return (LevelChunk) ((Level) (Object) this).getChunk(x, z, ChunkStatus.FULL, true);
    }
}
