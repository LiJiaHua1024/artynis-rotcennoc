package io.github.lijiahua1024.rotcennoc.testmods.render.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import io.github.lijiahua1024.rotcennoc.testmods.render.client.RenderProbeState;
import net.minecraft.client.renderer.ChunkBufferBuilderPack;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.BlockRenderDispatcher;
import net.minecraft.client.renderer.chunk.RenderChunkRegion;
import net.minecraft.client.renderer.chunk.VisGraph;
import net.minecraft.core.BlockPos;
import net.minecraft.util.RandomSource;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.spongepowered.asm.mixin.injection.callback.LocalCapture;

import java.util.Set;

/**
 * Mirrors fabric-renderer-indigo ChunkBuilderBuiltChunkRebuildTaskMixin exact 10-local
 * CAPTURE_FAILHARD at BlockPos#betweenClosed and ModelBlockRenderer#clearCache anchor.
 */
@Mixin(targets = "net.minecraft.client.renderer.chunk.ChunkRenderDispatcher$RenderChunk$RebuildTask")
public abstract class RebuildTaskProbeMixin {
    @Inject(
            method = "compile(FFFLnet/minecraft/client/renderer/ChunkBufferBuilderPack;)Lnet/minecraft/client/renderer/chunk/ChunkRenderDispatcher$RenderChunk$RebuildTask$CompileResults;",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/core/BlockPos;betweenClosed(Lnet/minecraft/core/BlockPos;Lnet/minecraft/core/BlockPos;)Ljava/lang/Iterable;"
            ),
            locals = LocalCapture.CAPTURE_FAILHARD
    )
    private void artynis$probeBetweenClosedLocals(
            float x,
            float y,
            float z,
            ChunkBufferBuilderPack pack,
            CallbackInfoReturnable<?> cir,
            @Coerce Object compileResults,
            int i,
            BlockPos minPos,
            BlockPos maxPos,
            VisGraph visGraph,
            RenderChunkRegion region,
            PoseStack poseStack,
            Set<RenderType> initializedLayers,
            RandomSource random,
            BlockRenderDispatcher dispatcher
    ) {
        if (Thread.currentThread() != RenderProbeState.rebuildProbeThread) {
            return;
        }
        RenderProbeState.rebuildBetweenClosedHits++;
        RenderProbeState.rebuildLocalsNonNull = (compileResults != null && minPos != null && maxPos != null
                && visGraph != null && region != null && poseStack != null
                && initializedLayers != null && random != null && dispatcher != null);
    }

    @Inject(
            method = "compile(FFFLnet/minecraft/client/renderer/ChunkBufferBuilderPack;)Lnet/minecraft/client/renderer/chunk/ChunkRenderDispatcher$RenderChunk$RebuildTask$CompileResults;",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/renderer/block/ModelBlockRenderer;clearCache()V"
            )
    )
    private void artynis$probeClearCache(CallbackInfoReturnable<?> cir) {
        if (Thread.currentThread() == RenderProbeState.rebuildProbeThread) {
            RenderProbeState.rebuildClearCacheHits++;
        }
    }
}
