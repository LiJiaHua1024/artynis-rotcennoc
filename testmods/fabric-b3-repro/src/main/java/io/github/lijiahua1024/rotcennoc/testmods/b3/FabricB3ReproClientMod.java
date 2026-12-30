package io.github.lijiahua1024.rotcennoc.testmods.b3;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.renderer.v1.Renderer;
import net.fabricmc.fabric.api.renderer.v1.RendererAccess;
import net.fabricmc.fabric.api.renderer.v1.material.BlendMode;
import net.fabricmc.fabric.api.renderer.v1.material.RenderMaterial;
import net.fabricmc.fabric.api.renderer.v1.mesh.Mesh;
import net.fabricmc.fabric.api.renderer.v1.mesh.MeshBuilder;
import net.fabricmc.fabric.api.renderer.v1.mesh.QuadEmitter;
import net.fabricmc.fabric.api.renderer.v1.model.FabricBakedModel;
import net.fabricmc.fabric.api.renderer.v1.render.RenderContext;
import net.fabricmc.fabric.api.util.TriState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import java.util.function.Function;

public final class FabricB3ReproClientMod implements ClientModInitializer {
    private static final Logger LOGGER = LoggerFactory.getLogger("artynis-b3-repro");
    private static final String OUT_PATH = System.getProperty("artynis.b3.out", "");

    private static final AtomicBoolean PLACED = new AtomicBoolean(false);
    private static final AtomicBoolean EXECUTED = new AtomicBoolean(false);
    private static final AtomicBoolean WRITTEN = new AtomicBoolean(false);

    private static volatile int worldTicks = 0;
    private static volatile BlockPos targetPos;
    private static volatile JsonObject resultObj;

    @Override
    public void onInitializeClient() {
        if (OUT_PATH.isBlank()) {
            return;
        }
        Runtime.getRuntime().addShutdownHook(new Thread(FabricB3ReproClientMod::writeReportOnce, "artynis-b3-report"));
        ClientTickEvents.END_CLIENT_TICK.register(this::onEndClientTick);
    }

    private void onEndClientTick(Minecraft mc) {
        if (EXECUTED.get() || mc.level == null || mc.player == null) {
            return;
        }
        worldTicks++;
        if (worldTicks == 4 && PLACED.compareAndSet(false, true)) {
            Block panel = BuiltInRegistries.BLOCK.get(new ResourceLocation("artynis_forge_b3_repro", "dynamic_panel"));
            BlockPos pos = mc.player.blockPosition().above(2);
            targetPos = pos;
            BlockState state = panel.defaultBlockState();
            MinecraftServer srv = mc.getSingleplayerServer();
            if (srv != null) {
                ServerLevel sl = srv.overworld();
                sl.setBlockAndUpdate(pos, state);
            }
            mc.level.setBlock(pos, state, 3);
            return;
        }
        if (worldTicks < 10) {
            return;
        }
        if (!EXECUTED.compareAndSet(false, true)) {
            return;
        }
        resultObj = executeProbe(mc);
        writeReportOnce();
    }

    private static RenderContext makeProxyContext(QuadEmitter emitter) {
        return (RenderContext) Proxy.newProxyInstance(
                RenderContext.class.getClassLoader(),
                new Class<?>[]{RenderContext.class},
                (proxy, method, args) -> {
                    String name = method.getName();
                    if ("getEmitter".equals(name)) {
                        return emitter;
                    }
                    if ("isFaceCulled".equals(name)) {
                        return Boolean.FALSE;
                    }
                    if ("pushTransform".equals(name)) {
                        return Boolean.TRUE;
                    }
                    if ("hasTransform".equals(name)) {
                        return Boolean.FALSE;
                    }
                    Class<?> rt = method.getReturnType();
                    if (rt == boolean.class) return Boolean.FALSE;
                    if (rt == int.class) return 0;
                    return null;
                }
        );
    }

    private record EmittedQuadInfo(Direction cullFace, int tintIndex, boolean matchesCutoutAoOn, boolean matchesTranslucentAoOff) {}

    private static List<EmittedQuadInfo> captureBlockEmission(
            Renderer renderer, FabricBakedModel fbModel, ClientLevel level, BlockState state, BlockPos pos
    ) {
        MeshBuilder mb = renderer.meshBuilder();
        RenderContext ctx = makeProxyContext(mb.getEmitter());
        fbModel.emitBlockQuads(level, state, pos, () -> RandomSource.create(42L), ctx);
        Mesh mesh = mb.build();
        RenderMaterial expectedCutout = renderer.materialFinder()
                .clear().blendMode(BlendMode.CUTOUT).ambientOcclusion(TriState.TRUE).find();
        RenderMaterial expectedTrans = renderer.materialFinder()
                .clear().blendMode(BlendMode.TRANSLUCENT).ambientOcclusion(TriState.FALSE).find();
        List<EmittedQuadInfo> out = new ArrayList<>();
        mesh.forEach(qv -> {
            RenderMaterial m = qv.material();
            out.add(new EmittedQuadInfo(
                    qv.cullFace(),
                    qv.colorIndex(),
                    m == expectedCutout,
                    m == expectedTrans
            ));
        });
        return out;
    }

    private static JsonObject executeProbe(Minecraft mc) {
        JsonObject rep = new JsonObject();
        try {
            Block panel = BuiltInRegistries.BLOCK.get(new ResourceLocation("artynis_forge_b3_repro", "dynamic_panel"));
            BlockState state = panel.defaultBlockState();
            BlockPos pos = targetPos != null ? targetPos : mc.player.blockPosition().above(2);
            if (!mc.level.getBlockState(pos).is(panel)) {
                mc.level.setBlock(pos, state, 3);
            }
            BlockEntity be = mc.level.getBlockEntity(pos);
            rep.addProperty("block_entity_present", be != null);

            BakedModel model = mc.getBlockRenderer().getBlockModel(state);
            rep.addProperty("model_class", model.getClass().getName());

            FabricBakedModel fbModel = (FabricBakedModel) model;
            boolean isVanilla = fbModel.isVanillaAdapter();
            rep.addProperty("is_vanilla_adapter", isVanilla);

            boolean hasConcreteEmitBlock = hasClassHierarchyMethod(model.getClass(), "emitBlockQuads");
            boolean hasConcreteEmitItem = hasClassHierarchyMethod(model.getClass(), "emitItemQuads");
            boolean hasConcreteIsVanilla = hasClassHierarchyMethod(model.getClass(), "isVanillaAdapter");
            rep.addProperty("has_concrete_is_vanilla", hasConcreteIsVanilla);
            rep.addProperty("has_concrete_emit_block", hasConcreteEmitBlock);
            rep.addProperty("has_concrete_emit_item", hasConcreteEmitItem);

            AtomicInteger tesselatedVertices = new AtomicInteger(0);
            boolean tesselateAssertionError = false;
            String tesselateError = "";
            VertexConsumer countingConsumer = new CountingVertexConsumer(tesselatedVertices);
            try {
                mc.getBlockRenderer().getModelRenderer().tesselateBlock(
                        mc.level, model, state, pos, new PoseStack(), countingConsumer,
                        false, RandomSource.create(42L), 42L, OverlayTexture.NO_OVERLAY
                );
            } catch (AssertionError ae) {
                tesselateAssertionError = true;
                tesselateError = ae.toString();
            } catch (Throwable t) {
                tesselateError = t.toString();
            }
            rep.addProperty("tesselated_vertices", tesselatedVertices.get());
            rep.addProperty("tesselate_3arg_assertion_error", tesselateAssertionError);
            rep.addProperty("tesselate_error", tesselateError);

            Renderer renderer = RendererAccess.INSTANCE.getRenderer();
            rep.addProperty("renderer_present", renderer != null);
            List<EmittedQuadInfo> initialQuads = List.of();
            boolean emitAssertionError = false;
            if (renderer != null) {
                try {
                    initialQuads = captureBlockEmission(renderer, fbModel, mc.level, state, pos);
                } catch (AssertionError ae) {
                    emitAssertionError = true;
                }
            }
            rep.addProperty("emit_3arg_assertion_error", emitAssertionError);
            rep.addProperty("initial_block_quad_count", initialQuads.size());
            boolean sawCutout427 = initialQuads.stream().anyMatch(
                    q -> q.cullFace() == Direction.UP && q.tintIndex() == 427 && q.matchesCutoutAoOn()
            );
            boolean sawTrans428 = initialQuads.stream().anyMatch(
                    q -> q.cullFace() == null && q.tintIndex() == 428 && q.matchesTranslucentAoOff()
            );
            rep.addProperty("saw_cutout_ao_on_427", sawCutout427);
            rep.addProperty("saw_translucent_ao_off_428", sawTrans428);

            boolean bridgeClassPresent = false;
            boolean workerSawRefreshed777 = false;
            boolean itemMultiPassOk = false;
            boolean shadowHookOk = false;
            boolean layerOverrideHookOk = false;

            ClassLoader cl = FabricB3ReproClientMod.class.getClassLoader();
            Class<?> bridgeCls = null;
            try {
                bridgeCls = Class.forName("io.github.lijiahua1024.rotcennoc.kernel.bridge.ArtynisFrapiBridge", true, cl);
                bridgeClassPresent = true;
            } catch (ClassNotFoundException ignored) {
                bridgeClassPresent = false;
            }
            rep.addProperty("bridge_class_present", bridgeClassPresent);

            if (bridgeClassPresent && renderer != null && be != null && !isVanilla) {
                Method updateCode = be.getClass().getMethod("updateCodeForProbe", int.class);
                updateCode.invoke(be, 77);
                Method refreshMdm = bridgeCls.getMethod("refreshModelDataOnMainThread", Object.class);
                refreshMdm.invoke(null, mc.level);

                ExecutorService pool = Executors.newSingleThreadExecutor();
                try {
                    Callable<List<EmittedQuadInfo>> workerTask =
                            () -> captureBlockEmission(renderer, fbModel, mc.level, state, pos);
                    List<EmittedQuadInfo> workerQuads = pool.submit(workerTask).get(10, TimeUnit.SECONDS);
                    workerSawRefreshed777 = workerQuads.stream().anyMatch(
                            q -> q.cullFace() == Direction.UP && q.tintIndex() == 777 && q.matchesCutoutAoOn()
                    ) && workerQuads.stream().anyMatch(
                            q -> q.cullFace() == null && q.tintIndex() == 778 && q.matchesTranslucentAoOff()
                    );
                } finally {
                    pool.shutdownNow();
                }

                MeshBuilder itemMb = renderer.meshBuilder();
                fbModel.emitItemQuads(new ItemStack(panel), () -> RandomSource.create(1L), makeProxyContext(itemMb.getEmitter()));
                List<Integer> itemTints = new ArrayList<>();
                itemMb.build().forEach(qv -> itemTints.add(qv.colorIndex()));
                JsonArray itemArr = new JsonArray();
                itemTints.forEach(itemArr::add);
                rep.add("item_pass_tints", itemArr);
                itemMultiPassOk = itemTints.size() == 2 && itemTints.contains(101) && itemTints.contains(202);

                Class<?> hooksCls = Class.forName("io.github.lijiahua1024.rotcennoc.kernel.bridge.ArtynisRenderHooks", true, cl);
                Class<?> compatHooksCls = Class.forName("io.github.lijiahua1024.rotcennoc.kernel.api.compat.CompatHooks", true, cl);
                Method clearHooks = compatHooksCls.getMethod("clearForTest");
                Method regHook = compatHooksCls.getMethod("register", String.class, Class.class, Object.class);
                Method isShadow = hooksCls.getMethod("isShadowPass");
                String shadowId = (String) hooksCls.getField("HOOK_IS_SHADOW_PASS").get(null);
                String layerId = (String) hooksCls.getField("HOOK_BLOCK_LAYER_OVERRIDE").get(null);

                clearHooks.invoke(null);
                boolean beforeShadow = (Boolean) isShadow.invoke(null);
                AtomicBoolean shadowState = new AtomicBoolean(true);
                regHook.invoke(null, shadowId, BooleanSupplier.class, (BooleanSupplier) shadowState::get);
                boolean duringShadow = (Boolean) isShadow.invoke(null);
                shadowState.set(false);
                boolean afterShadow = (Boolean) isShadow.invoke(null);
                shadowHookOk = (!beforeShadow) && duringShadow && (!afterShadow);

                Function<Object, Object> overrideFn = s -> s == state ? RenderType.tripwire() : null;
                regHook.invoke(null, layerId, Function.class, overrideFn);
                List<EmittedQuadInfo> overriddenQuads = captureBlockEmission(renderer, fbModel, mc.level, state, pos);
                layerOverrideHookOk = overriddenQuads.size() == 1
                        && overriddenQuads.get(0).cullFace() == Direction.NORTH
                        && overriddenQuads.get(0).tintIndex() == 999;
                clearHooks.invoke(null);
            }

            rep.addProperty("worker_saw_refreshed_777", workerSawRefreshed777);
            rep.addProperty("item_multi_pass_ok", itemMultiPassOk);
            rep.addProperty("shadow_hook_ok", shadowHookOk);
            rep.addProperty("layer_override_hook_ok", layerOverrideHookOk);

            boolean passed = !isVanilla
                    && hasConcreteIsVanilla
                    && hasConcreteEmitBlock
                    && hasConcreteEmitItem
                    && !tesselateAssertionError
                    && tesselatedVertices.get() >= 8
                    && !emitAssertionError
                    && initialQuads.size() == 2
                    && sawCutout427
                    && sawTrans428
                    && bridgeClassPresent
                    && workerSawRefreshed777
                    && itemMultiPassOk
                    && shadowHookOk
                    && layerOverrideHookOk;
            rep.addProperty("passed", passed);
            LOGGER.info("[B3-REPRO] passed={} details={}", passed, rep);
        } catch (Throwable t) {
            rep.addProperty("passed", false);
            rep.addProperty("error", t.getClass().getName() + ": " + t.getMessage());
            LOGGER.error("[B3-REPRO] Unexpected failure", t);
        }
        return rep;
    }

    private static boolean hasClassHierarchyMethod(Class<?> cls, String methodName) {
        for (Class<?> cur = cls; cur != null && cur != Object.class; cur = cur.getSuperclass()) {
            for (Method m : cur.getDeclaredMethods()) {
                if (methodName.equals(m.getName())) {
                    return true;
                }
            }
        }
        return false;
    }

    private static void writeReportOnce() {
        if (OUT_PATH.isBlank() || !WRITTEN.compareAndSet(false, true)) {
            return;
        }
        JsonObject obj = resultObj;
        if (obj == null) {
            obj = new JsonObject();
            obj.addProperty("passed", false);
            obj.addProperty("error", "Probe did not complete before shutdown");
        }
        try {
            Path p = Path.of(OUT_PATH);
            if (p.getParent() != null) {
                Files.createDirectories(p.getParent());
            }
            Files.writeString(p, new GsonBuilder().setPrettyPrinting().create().toJson(obj) + "\n", StandardCharsets.UTF_8);
        } catch (IOException e) {
            LOGGER.error("[B3-REPRO] Failed to write report", e);
        }
    }

    private static final class CountingVertexConsumer implements VertexConsumer {
        private final AtomicInteger vertices;

        CountingVertexConsumer(AtomicInteger vertices) {
            this.vertices = vertices;
        }

        @Override public VertexConsumer vertex(double x, double y, double z) { return this; }
        @Override public VertexConsumer color(int r, int g, int b, int a) { return this; }
        @Override public VertexConsumer uv(float u, float v) { return this; }
        @Override public VertexConsumer overlayCoords(int u, int v) { return this; }
        @Override public VertexConsumer uv2(int u, int v) { return this; }
        @Override public VertexConsumer normal(float x, float y, float z) { return this; }
        @Override public void endVertex() { vertices.incrementAndGet(); }
        @Override public void defaultColor(int r, int g, int b, int a) {}
        @Override public void unsetDefaultColor() {}
    }
}
