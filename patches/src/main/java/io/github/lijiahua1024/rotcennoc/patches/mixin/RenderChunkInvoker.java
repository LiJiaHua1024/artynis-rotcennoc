package io.github.lijiahua1024.rotcennoc.patches.mixin;

import com.mojang.blaze3d.vertex.BufferBuilder;
import net.minecraft.client.renderer.chunk.ChunkRenderDispatcher;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(ChunkRenderDispatcher.RenderChunk.class)
public interface RenderChunkInvoker {
    @Invoker("beginLayer")
    void artynis$beginLayer(BufferBuilder bufferBuilder);
}
