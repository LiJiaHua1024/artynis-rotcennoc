package io.github.lijiahua1024.rotcennoc.patches.mixin;

import io.github.lijiahua1024.rotcennoc.kernel.KernelConfig;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.world.level.chunk.ChunkAccess;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Task 23 chunkmap group (ChunkMap#m_140258_ / save) conflict patch anchor:
 * keeps this handwritten entry tied to the conflicting method while the Forge
 * ChunkDataEvent.Save behaviour is posted from ChunkSerializerSaveMixin so it also
 * runs under a mod @Overwrite of ChunkMap.save.
 */
@Mixin(value = ChunkMap.class, priority = 1500)
public abstract class ChunkMapConflictMixin {
    @Inject(method = "save(Lnet/minecraft/world/level/chunk/ChunkAccess;)Z", at = @At("HEAD"))
    private void artynis$saveAnchor(ChunkAccess chunk, CallbackInfoReturnable<Boolean> cir) {
        if (!KernelConfig.isEnabled()) {
            return;
        }
    }
}
