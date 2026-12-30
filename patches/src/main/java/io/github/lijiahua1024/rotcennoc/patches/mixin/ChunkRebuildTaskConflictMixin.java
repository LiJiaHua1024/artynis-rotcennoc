package io.github.lijiahua1024.rotcennoc.patches.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import io.github.lijiahua1024.rotcennoc.kernel.KernelConfig;
import io.github.lijiahua1024.rotcennoc.patches.bridge.ClientChunkRebuildBridge;
import net.minecraft.client.renderer.ChunkBufferBuilderPack;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.BlockRenderDispatcher;
import net.minecraft.client.renderer.chunk.ChunkRenderDispatcher;
import net.minecraft.client.renderer.chunk.RenderChunkRegion;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.BlockPos;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Set;

/**
 * Handwritten stackable patch for ChunkRenderDispatcher$RenderChunk$RebuildTask#compile (m_234467_):
 * keeps vanilla LVT and 7-arg renderBatched anchor intact for fabric-renderer-indigo
 * ChunkBuilderBuiltChunkRebuildTaskMixin while routing non-Fabric-custom models through Forge
 * ModelData, multi-layer BakedModel#getRenderTypes, and 9-arg BlockRenderDispatcher#renderBatched.
 */
@Mixin(targets = "net.minecraft.client.renderer.chunk.ChunkRenderDispatcher$RenderChunk$RebuildTask", priority = 1100)
public abstract class ChunkRebuildTaskConflictMixin {
    @Unique
    private boolean artynis$forgeActive;

    @Unique
    private boolean artynis$skipFirst;

    @Unique
    private Object artynis$currentModelData;

    @Unique
    private RenderType artynis$firstRenderType;

    @Unique
    private List<RenderType> artynis$extraRenderTypes;

    @Unique
    private BlockPos artynis$currentPos;

    @Unique
    private BlockState artynis$currentState;

    @Unique
    private void artynis$clearBlockState() {
        this.artynis$forgeActive = false;
        this.artynis$skipFirst = false;
        this.artynis$currentModelData = null;
        this.artynis$firstRenderType = null;
        this.artynis$extraRenderTypes = null;
        this.artynis$currentPos = null;
        this.artynis$currentState = null;
    }

    @Inject(
            method = "compile(FFFLnet/minecraft/client/renderer/ChunkBufferBuilderPack;)Lnet/minecraft/client/renderer/chunk/ChunkRenderDispatcher$RenderChunk$RebuildTask$CompileResults;",
            at = @At("HEAD")
    )
    private void artynis$resetOnHead(CallbackInfoReturnable<?> cir) {
        artynis$clearBlockState();
    }

    @Inject(
            method = "compile(FFFLnet/minecraft/client/renderer/ChunkBufferBuilderPack;)Lnet/minecraft/client/renderer/chunk/ChunkRenderDispatcher$RenderChunk$RebuildTask$CompileResults;",
            at = @At("RETURN")
    )
    private void artynis$resetOnReturn(CallbackInfoReturnable<?> cir) {
        artynis$clearBlockState();
    }

    @WrapOperation(
            method = "compile(FFFLnet/minecraft/client/renderer/ChunkBufferBuilderPack;)Lnet/minecraft/client/renderer/chunk/ChunkRenderDispatcher$RenderChunk$RebuildTask$CompileResults;",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/renderer/ItemBlockRenderTypes;getChunkRenderType(Lnet/minecraft/world/level/block/state/BlockState;)Lnet/minecraft/client/renderer/RenderType;"
            )
    )
    private RenderType artynis$resolveForgeRenderTypes(
            BlockState state,
            Operation<RenderType> original,
            @Local RenderChunkRegion region,
            @Local RandomSource random,
            @Local BlockRenderDispatcher dispatcher,
            @Local(index = 16) BlockPos pos
    ) {
        artynis$clearBlockState();
        if (!KernelConfig.isEnabled()) {
            return original.call(state);
        }
        BakedModel model = dispatcher.getBlockModel(state);
        if (ClientChunkRebuildBridge.isFabricCustomModel(model)) {
            return original.call(state);
        }
        Object baseData = ClientChunkRebuildBridge.getTaskModelData(this, pos);
        Object modelData = ClientChunkRebuildBridge.getModelData(model, region, pos, state, baseData);
        random.setSeed(state.getSeed(pos));
        Iterable<RenderType> renderTypes = ClientChunkRebuildBridge.getRenderTypes(model, state, random, modelData);
        Iterator<RenderType> it = renderTypes.iterator();
        this.artynis$forgeActive = true;
        this.artynis$currentModelData = modelData;
        this.artynis$currentPos = pos;
        this.artynis$currentState = state;
        if (!it.hasNext()) {
            this.artynis$skipFirst = true;
            return original.call(state);
        }
        RenderType first = it.next();
        this.artynis$firstRenderType = first;
        if (it.hasNext()) {
            List<RenderType> extras = new ArrayList<>();
            while (it.hasNext()) {
                extras.add(it.next());
            }
            this.artynis$extraRenderTypes = extras;
        }
        return first;
    }

    @WrapOperation(
            method = "compile(FFFLnet/minecraft/client/renderer/ChunkBufferBuilderPack;)Lnet/minecraft/client/renderer/chunk/ChunkRenderDispatcher$RenderChunk$RebuildTask$CompileResults;",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/renderer/block/BlockRenderDispatcher;renderBatched(Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/BlockAndTintGetter;Lcom/mojang/blaze3d/vertex/PoseStack;Lcom/mojang/blaze3d/vertex/VertexConsumer;ZLnet/minecraft/util/RandomSource;)V"
            )
    )
    private void artynis$renderBatchedForge(
            BlockRenderDispatcher dispatcher,
            BlockState state,
            BlockPos pos,
            BlockAndTintGetter level,
            PoseStack poseStack,
            VertexConsumer consumer,
            boolean checkSides,
            RandomSource random,
            Operation<Void> original
    ) {
        if (!this.artynis$forgeActive) {
            original.call(dispatcher, state, pos, level, poseStack, consumer, checkSides, random);
            return;
        }
        if (!this.artynis$skipFirst) {
            ClientChunkRebuildBridge.renderBatched(
                    dispatcher, state, pos, level, poseStack, consumer, checkSides, random,
                    this.artynis$currentModelData, this.artynis$firstRenderType);
        }
    }

    @Inject(
            method = "compile(FFFLnet/minecraft/client/renderer/ChunkBufferBuilderPack;)Lnet/minecraft/client/renderer/chunk/ChunkRenderDispatcher$RenderChunk$RebuildTask$CompileResults;",
            at = @At(
                    value = "INVOKE",
                    target = "Lcom/mojang/blaze3d/vertex/PoseStack;popPose()V",
                    shift = At.Shift.AFTER
            )
    )
    private void artynis$renderExtraForgeLayers(
            float x,
            float y,
            float z,
            ChunkBufferBuilderPack pack,
            CallbackInfoReturnable<?> cir,
            @Local RenderChunkRegion region,
            @Local PoseStack poseStack,
            @Local Set<RenderType> initializedLayers,
            @Local RandomSource random,
            @Local BlockRenderDispatcher dispatcher
    ) {
        List<RenderType> extras = this.artynis$extraRenderTypes;
        BlockPos pos = this.artynis$currentPos;
        BlockState state = this.artynis$currentState;
        if (extras != null && !extras.isEmpty() && pos != null && state != null) {
            Object modelData = this.artynis$currentModelData;
            ChunkRenderDispatcher.RenderChunk renderChunk = ClientChunkRebuildBridge.getOuterRenderChunk(this);
            for (RenderType rt : extras) {
                BufferBuilder buf = pack.builder(rt);
                if (initializedLayers.add(rt)) {
                    ((RenderChunkInvoker) (Object) renderChunk).artynis$beginLayer(buf);
                }
                poseStack.pushPose();
                poseStack.translate(
                        (float) (pos.getX() & 15),
                        (float) (pos.getY() & 15),
                        (float) (pos.getZ() & 15));
                ClientChunkRebuildBridge.renderBatched(
                        dispatcher, state, pos, region, poseStack, buf, true, random, modelData, rt);
                poseStack.popPose();
            }
        }
        artynis$clearBlockState();
    }
}
