package io.github.lijiahua1024.rotcennoc.kernel.bridge;

import net.fabricmc.fabric.api.renderer.v1.Renderer;
import net.fabricmc.fabric.api.renderer.v1.RendererAccess;
import net.fabricmc.fabric.api.renderer.v1.material.BlendMode;
import net.fabricmc.fabric.api.renderer.v1.material.MaterialFinder;
import net.fabricmc.fabric.api.renderer.v1.material.RenderMaterial;
import net.fabricmc.fabric.api.renderer.v1.mesh.QuadEmitter;
import net.fabricmc.fabric.api.renderer.v1.model.FabricBakedModel;
import net.fabricmc.fabric.api.renderer.v1.render.RenderContext;
import net.fabricmc.fabric.api.util.TriState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.block.state.BlockState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.Supplier;

/**
 * Package-private FRAPI quad emitter implementation loaded lazily only when
 * {@link ArtynisFrapiBridge#isFrapiAvailable()} is {@code true}.
 */
final class FrapiEmitterImpl {
    private static final Logger LOGGER = LoggerFactory.getLogger("artynis-frapi-bridge");
    private static final Direction[] DIRS = Direction.values();

    private FrapiEmitterImpl() {}

    static void probeIsVanillaAdapter(Object modelObj) {
        if (modelObj instanceof FabricBakedModel fbModel) {
            fbModel.isVanillaAdapter();
        }
    }

    @SuppressWarnings("unchecked")
    static void emitBlockQuads(
            Object modelObj,
            Object blockViewObj,
            Object stateObj,
            Object posObj,
            Supplier<?> rawRandomSupplier,
            Object contextObj
    ) {
        if (!(modelObj instanceof BakedModel model) || !(contextObj instanceof RenderContext context)) {
            return;
        }
        BlockAndTintGetter blockView = (blockViewObj instanceof BlockAndTintGetter b) ? b : null;
        BlockState state = (stateObj instanceof BlockState s) ? s : null;
        BlockPos pos = (posObj instanceof BlockPos p) ? p : null;
        Supplier<RandomSource> randomSupplier = castRandomSupplier(rawRandomSupplier);

        FrapiClientModelHelper.ensureInit();
        Renderer renderer = RendererAccess.INSTANCE.getRenderer();
        if (renderer == null
                || FrapiClientModelHelper.mModelGetRenderTypes == null
                || FrapiClientModelHelper.mModelGetQuads5 == null) {
            emitFallbackVanillaQuads(model, state, randomSupplier, context);
            return;
        }

        try {
            Object baseData = FrapiClientModelHelper.getCachedModelData(blockView, pos);
            Object modelData = (FrapiClientModelHelper.mModelGetModelData != null && blockView != null && pos != null && state != null)
                    ? FrapiClientModelHelper.mModelGetModelData.invoke(model, blockView, pos, state, baseData)
                    : baseData;
            if (modelData == null) {
                modelData = FrapiClientModelHelper.modelDataEmpty;
            }

            Iterable<RenderType> renderTypes = resolveBlockRenderTypes(model, state, randomSupplier, modelData);
            MaterialFinder finder = renderer.materialFinder();
            QuadEmitter emitter = context.getEmitter();

            for (RenderType rt : renderTypes) {
                if (rt == null) {
                    continue;
                }
                boolean layerAo = FrapiClientModelHelper.mModelUseAo2 != null
                        ? (Boolean) FrapiClientModelHelper.mModelUseAo2.invoke(model, state, rt)
                        : model.useAmbientOcclusion();
                BlendMode bm = BlendMode.fromRenderLayer(rt);
                RenderMaterial matAoOn = finder.clear().blendMode(bm).ambientOcclusion(TriState.of(layerAo)).find();
                RenderMaterial matAoOff = layerAo
                        ? finder.clear().blendMode(bm).ambientOcclusion(TriState.FALSE).find()
                        : matAoOn;

                for (Direction dir : DIRS) {
                    if (context.isFaceCulled(dir)) {
                        continue;
                    }
                    List<BakedQuad> quads = FrapiClientModelHelper.getQuads5Or3(
                            model, state, dir, randomSupplier.get(), modelData, rt
                    );
                    emitQuadList(emitter, finder, bm, layerAo, quads, dir, matAoOn, matAoOff);
                }
                List<BakedQuad> unculled = FrapiClientModelHelper.getQuads5Or3(
                        model, state, null, randomSupplier.get(), modelData, rt
                );
                emitQuadList(emitter, finder, bm, layerAo, unculled, null, matAoOn, matAoOff);
            }
        } catch (Throwable t) {
            LOGGER.warn("[ArtynisFrapiBridge] emitBlockQuads failed for {}: {}", state, t.toString());
            emitFallbackVanillaQuads(model, state, randomSupplier, context);
        }
    }

    @SuppressWarnings("unchecked")
    private static Iterable<RenderType> resolveBlockRenderTypes(
            BakedModel model,
            BlockState state,
            Supplier<RandomSource> randomSupplier,
            Object modelData
    ) throws Exception {
        Object override = ArtynisRenderHooks.queryBlockLayerOverride(state);
        if (override instanceof RenderType singleRt) {
            return Collections.singletonList(singleRt);
        }
        if (override instanceof Iterable<?> iter) {
            List<RenderType> out = new ArrayList<>();
            for (Object elem : iter) {
                if (elem instanceof RenderType rt) {
                    out.add(rt);
                }
            }
            if (!out.isEmpty()) {
                return out;
            }
        }
        Iterable<RenderType> types = (Iterable<RenderType>) FrapiClientModelHelper.mModelGetRenderTypes.invoke(
                model, state, randomSupplier.get(), modelData
        );
        return types != null ? types : Collections.emptyList();
    }

    @SuppressWarnings("unchecked")
    static void emitItemQuads(
            Object modelObj,
            Object stackObj,
            Supplier<?> rawRandomSupplier,
            Object contextObj
    ) {
        if (!(modelObj instanceof BakedModel model) || !(contextObj instanceof RenderContext context)) {
            return;
        }
        ItemStack stack = (stackObj instanceof ItemStack s) ? s : ItemStack.EMPTY;
        Supplier<RandomSource> randomSupplier = castRandomSupplier(rawRandomSupplier);

        FrapiClientModelHelper.ensureInit();
        Renderer renderer = RendererAccess.INSTANCE.getRenderer();
        if (renderer == null || FrapiClientModelHelper.mModelGetRenderPasses == null) {
            emitFallbackVanillaQuads(model, null, randomSupplier, context);
            return;
        }

        try {
            boolean fabulous = true;
            try {
                if (Minecraft.getInstance() != null && Minecraft.getInstance().options != null) {
                    fabulous = Minecraft.useShaderTransparency();
                }
            } catch (Throwable ignored) {
                // Default to true if graphics options are not yet initialized
            }

            List<BakedModel> passes = (List<BakedModel>) FrapiClientModelHelper.mModelGetRenderPasses.invoke(
                    model, stack, fabulous
            );
            if (passes == null || passes.isEmpty()) {
                return;
            }

            MaterialFinder finder = renderer.materialFinder();
            QuadEmitter emitter = context.getEmitter();
            Object emptyData = FrapiClientModelHelper.modelDataEmpty;

            for (BakedModel pass : passes) {
                if (pass == null) {
                    continue;
                }
                if (pass != model && ((Object) pass) instanceof FabricBakedModel fbPass && !fbPass.isVanillaAdapter()) {
                    fbPass.emitItemQuads(stack, randomSupplier, context);
                    continue;
                }

                List<RenderType> itemRts = null;
                if (FrapiClientModelHelper.mModelGetItemRenderTypes != null) {
                    try {
                        itemRts = (List<RenderType>) FrapiClientModelHelper.mModelGetItemRenderTypes.invoke(
                                pass, stack, fabulous
                        );
                    } catch (Throwable ignored) {
                        itemRts = null;
                    }
                }
                if (itemRts == null || itemRts.isEmpty()) {
                    itemRts = Collections.singletonList(null);
                }

                for (RenderType itemRt : itemRts) {
                    BlendMode bm = itemRt != null ? BlendMode.fromRenderLayer(itemRt) : BlendMode.DEFAULT;
                    boolean passAo = pass.useAmbientOcclusion();
                    RenderMaterial matAoOn = finder.clear().blendMode(bm).find();
                    RenderMaterial matAoOff = passAo
                            ? finder.clear().blendMode(bm).ambientOcclusion(TriState.FALSE).find()
                            : matAoOn;

                    for (Direction dir : DIRS) {
                        List<BakedQuad> quads = FrapiClientModelHelper.getQuads5Or3(
                                pass, null, dir, randomSupplier.get(), emptyData, itemRt
                        );
                        emitQuadList(emitter, finder, bm, passAo, quads, dir, matAoOn, matAoOff);
                    }
                    List<BakedQuad> unculled = FrapiClientModelHelper.getQuads5Or3(
                            pass, null, null, randomSupplier.get(), emptyData, itemRt
                    );
                    emitQuadList(emitter, finder, bm, passAo, unculled, null, matAoOn, matAoOff);
                }
            }
        } catch (Throwable t) {
            LOGGER.warn("[ArtynisFrapiBridge] emitItemQuads failed for {}: {}", stack, t.toString());
            emitFallbackVanillaQuads(model, null, randomSupplier, context);
        }
    }

    @SuppressWarnings("unchecked")
    private static Supplier<RandomSource> castRandomSupplier(Supplier<?> raw) {
        if (raw != null) {
            return () -> {
                Object r = raw.get();
                return (r instanceof RandomSource rs) ? rs : RandomSource.create(42L);
            };
        }
        return () -> RandomSource.create(42L);
    }

    private static void emitQuadList(
            QuadEmitter emitter,
            MaterialFinder finder,
            BlendMode blendMode,
            boolean layerAo,
            List<BakedQuad> quads,
            Direction cullFace,
            RenderMaterial matAoOn,
            RenderMaterial matAoOff
    ) {
        if (quads == null || quads.isEmpty()) {
            return;
        }
        for (int i = 0, n = quads.size(); i < n; i++) {
            BakedQuad q = quads.get(i);
            if (q == null) {
                continue;
            }
            boolean quadAo = layerAo;
            if (quadAo && FrapiClientModelHelper.mBakedQuadHasAo != null) {
                try {
                    quadAo = (Boolean) FrapiClientModelHelper.mBakedQuadHasAo.invoke(q);
                } catch (Throwable ignored) {
                    quadAo = layerAo;
                }
            }
            RenderMaterial mat;
            if (!q.isShade()) {
                mat = finder.clear()
                        .blendMode(blendMode)
                        .ambientOcclusion(TriState.of(quadAo))
                        .disableDiffuse(true)
                        .find();
            } else {
                mat = quadAo ? matAoOn : matAoOff;
            }
            emitter.fromVanilla(q, mat, cullFace);
            emitter.emit();
        }
    }

    private static void emitFallbackVanillaQuads(
            BakedModel model,
            BlockState state,
            Supplier<RandomSource> randomSupplier,
            RenderContext context
    ) {
        Renderer renderer = RendererAccess.INSTANCE.getRenderer();
        RenderMaterial mat = renderer != null ? renderer.materialFinder().find() : null;
        QuadEmitter emitter = context.getEmitter();
        for (Direction dir : DIRS) {
            if (context.isFaceCulled(dir)) {
                continue;
            }
            for (BakedQuad q : model.getQuads(state, dir, randomSupplier.get())) {
                emitter.fromVanilla(q, mat, dir);
                emitter.emit();
            }
        }
        for (BakedQuad q : model.getQuads(state, null, randomSupplier.get())) {
            emitter.fromVanilla(q, mat, null);
            emitter.emit();
        }
    }
}
