package io.github.lijiahua1024.rotcennoc.patches.bridge;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import io.github.lijiahua1024.rotcennoc.kernel.bridge.ArtynisFrapiBridge;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.BlockRenderDispatcher;
import net.minecraft.client.renderer.chunk.ChunkRenderDispatcher;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.BlockPos;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.block.state.BlockState;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Field;
import java.lang.reflect.Method;

/**
 * Client-only bridge for ChunkRenderDispatcher$RenderChunk$RebuildTask#compile (m_234467_),
 * delegating Fabric custom FabricBakedModels to Indigo while routing vanilla/Forge models
 * through Forge ModelData, multi-layer getRenderTypes, and 9-arg renderBatched.
 */
public final class ClientChunkRebuildBridge {
    private static volatile MethodHandle taskGetModelData;
    private static volatile MethodHandle taskOuterRenderChunk;
    private static volatile MethodHandle modelGetModelData;
    private static volatile MethodHandle modelGetRenderTypes;
    private static volatile MethodHandle renderBatchedForge;

    private static final boolean FRAPI_PRESENT = ClientChunkRebuildBridge.class.getClassLoader()
            .getResource("net/fabricmc/fabric/api/renderer/v1/model/FabricBakedModel.class") != null;

    private ClientChunkRebuildBridge() {}

    private static RuntimeException unwrap(Throwable t) {
        if (t instanceof RuntimeException re) {
            return re;
        }
        if (t instanceof Error err) {
            throw err;
        }
        return new IllegalStateException("Client chunk-rebuild bridge invocation failed", t);
    }

    public static boolean isFabricCustomModel(BakedModel model) {
        return FRAPI_PRESENT
                && model != null
                && FrapiModelCheck.isCustom(model)
                && !ArtynisFrapiBridge.isBridgedModel(model);
    }

    private static final class FrapiModelCheck {
        private FrapiModelCheck() {}

        static boolean isCustom(BakedModel model) {
            return !((net.fabricmc.fabric.api.renderer.v1.model.FabricBakedModel) model).isVanillaAdapter();
        }
    }

    public static Object getTaskModelData(Object rebuildTask, BlockPos pos) {
        try {
            MethodHandle mh = taskGetModelData;
            if (mh == null) {
                Method target = null;
                for (Class<?> cls = rebuildTask.getClass(); cls != null; cls = cls.getSuperclass()) {
                    try {
                        target = cls.getDeclaredMethod("getModelData", BlockPos.class);
                        break;
                    } catch (NoSuchMethodException ignored) {
                    }
                }
                if (target == null) {
                    throw new NoSuchMethodException("ChunkCompileTask#getModelData(BlockPos) not found");
                }
                target.setAccessible(true);
                mh = MethodHandles.lookup().unreflect(target)
                        .asType(MethodType.methodType(Object.class, Object.class, BlockPos.class));
                taskGetModelData = mh;
            }
            return mh.invokeExact(rebuildTask, pos);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    public static ChunkRenderDispatcher.RenderChunk getOuterRenderChunk(Object rebuildTask) {
        try {
            MethodHandle mh = taskOuterRenderChunk;
            if (mh == null) {
                Field target = null;
                for (Field f : rebuildTask.getClass().getDeclaredFields()) {
                    if (f.getType() == ChunkRenderDispatcher.RenderChunk.class) {
                        target = f;
                        break;
                    }
                }
                if (target == null) {
                    throw new NoSuchFieldException("RebuildTask outer RenderChunk field not found");
                }
                target.setAccessible(true);
                mh = MethodHandles.lookup().unreflectGetter(target)
                        .asType(MethodType.methodType(ChunkRenderDispatcher.RenderChunk.class, Object.class));
                taskOuterRenderChunk = mh;
            }
            return (ChunkRenderDispatcher.RenderChunk) mh.invokeExact(rebuildTask);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    public static Object getModelData(
            BakedModel model, BlockAndTintGetter region, BlockPos pos, BlockState state, Object baseModelData) {
        try {
            MethodHandle mh = modelGetModelData;
            if (mh == null) {
                Class<?> mdCls = Class.forName("net.minecraftforge.client.model.data.ModelData");
                mh = MethodHandles.publicLookup().findVirtual(
                                BakedModel.class, "getModelData",
                                MethodType.methodType(mdCls, BlockAndTintGetter.class, BlockPos.class, BlockState.class, mdCls))
                        .asType(MethodType.methodType(Object.class, BakedModel.class, BlockAndTintGetter.class,
                                BlockPos.class, BlockState.class, Object.class));
                modelGetModelData = mh;
            }
            return mh.invokeExact(model, region, pos, state, baseModelData);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    @SuppressWarnings("unchecked")
    public static Iterable<RenderType> getRenderTypes(
            BakedModel model, BlockState state, RandomSource random, Object modelData) {
        try {
            MethodHandle mh = modelGetRenderTypes;
            if (mh == null) {
                Class<?> mdCls = Class.forName("net.minecraftforge.client.model.data.ModelData");
                Class<?> setCls = Class.forName("net.minecraftforge.client.ChunkRenderTypeSet");
                mh = MethodHandles.publicLookup().findVirtual(
                                BakedModel.class, "getRenderTypes",
                                MethodType.methodType(setCls, BlockState.class, RandomSource.class, mdCls))
                        .asType(MethodType.methodType(Iterable.class, BakedModel.class, BlockState.class,
                                RandomSource.class, Object.class));
                modelGetRenderTypes = mh;
            }
            return (Iterable<RenderType>) mh.invokeExact(model, state, random, modelData);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    public static void renderBatched(
            BlockRenderDispatcher dispatcher,
            BlockState state,
            BlockPos pos,
            BlockAndTintGetter level,
            PoseStack poseStack,
            VertexConsumer consumer,
            boolean checkSides,
            RandomSource random,
            Object modelData,
            RenderType renderType
    ) {
        try {
            MethodHandle mh = renderBatchedForge;
            if (mh == null) {
                Class<?> mdCls = Class.forName("net.minecraftforge.client.model.data.ModelData");
                mh = MethodHandles.publicLookup().findVirtual(
                                BlockRenderDispatcher.class, "renderBatched",
                                MethodType.methodType(void.class, BlockState.class, BlockPos.class,
                                        BlockAndTintGetter.class, PoseStack.class, VertexConsumer.class,
                                        boolean.class, RandomSource.class, mdCls, RenderType.class))
                        .asType(MethodType.methodType(void.class, BlockRenderDispatcher.class, BlockState.class,
                                BlockPos.class, BlockAndTintGetter.class, PoseStack.class, VertexConsumer.class,
                                boolean.class, RandomSource.class, Object.class, RenderType.class));
                renderBatchedForge = mh;
            }
            mh.invokeExact(dispatcher, state, pos, level, poseStack, consumer, checkSides, random, modelData, renderType);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }
}
