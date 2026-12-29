package io.github.lijiahua1024.rotcennoc.patches.mixin;

import io.github.lijiahua1024.rotcennoc.kernel.KernelConfig;
import io.github.lijiahua1024.rotcennoc.patches.bridge.ChunkDataEventBridge;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.storage.ChunkSerializer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Task 23 chunkmap group (ChunkMap#m_140258_ / save) conflict patch:
 * posts Forge's ChunkDataEvent.Save right after ChunkSerializer.write returns the
 * chunk tag, which keeps working when a mod @Overwrite replaces ChunkMap.save.
 */
@Mixin(value = ChunkSerializer.class, priority = 1500)
public abstract class ChunkSerializerSaveMixin {
    @Inject(
            method = "write(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/world/level/chunk/ChunkAccess;)Lnet/minecraft/nbt/CompoundTag;",
            at = @At("RETURN")
    )
    private static void artynis$postChunkDataSave(ServerLevel level, ChunkAccess chunk, CallbackInfoReturnable<CompoundTag> cir) {
        if (!KernelConfig.isEnabled()) {
            return;
        }
        CompoundTag tag = cir.getReturnValue();
        if (tag != null) {
            ChunkDataEventBridge.postSave(chunk, level, tag);
        }
    }
}
