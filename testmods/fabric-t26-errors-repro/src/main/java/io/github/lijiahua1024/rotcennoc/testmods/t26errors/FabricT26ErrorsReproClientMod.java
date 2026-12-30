package io.github.lijiahua1024.rotcennoc.testmods.t26errors;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.renderer.v1.Renderer;
import net.fabricmc.fabric.api.renderer.v1.RendererAccess;
import net.fabricmc.fabric.api.renderer.v1.mesh.MeshBuilder;
import net.fabricmc.fabric.api.renderer.v1.mesh.QuadEmitter;
import net.fabricmc.fabric.api.renderer.v1.model.FabricBakedModel;
import net.fabricmc.fabric.api.renderer.v1.render.RenderContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

public final class FabricT26ErrorsReproClientMod implements ClientModInitializer {
    private static final Logger LOGGER = LoggerFactory.getLogger("artynis-t26-errors-repro");
    private static final String OUT_PATH = System.getProperty("artynis.t26errors.out", "");

    private static final AtomicBoolean EXECUTED = new AtomicBoolean(false);
    private static final AtomicBoolean WRITTEN = new AtomicBoolean(false);
    private static int worldTicks = 0;
    private static volatile JsonObject resultObj;

    @Override
    public void onInitializeClient() {
        if (OUT_PATH.isBlank()) {
            return;
        }
        Runtime.getRuntime().addShutdownHook(new Thread(FabricT26ErrorsReproClientMod::writeReportOnce, "t26-errors-report"));
        ClientTickEvents.END_CLIENT_TICK.register(this::onEndClientTick);
    }

    private void onEndClientTick(Minecraft mc) {
        if (EXECUTED.get() || mc.level == null || mc.player == null) {
            return;
        }
        worldTicks++;
        if (worldTicks < 8) {
            return;
        }
        if (!EXECUTED.compareAndSet(false, true)) {
            return;
        }
        resultObj = executeProbes(mc);
        writeReportOnce();
    }

    private static RenderContext makeProxyContext(QuadEmitter emitter) {
        return (RenderContext) Proxy.newProxyInstance(
                RenderContext.class.getClassLoader(),
                new Class<?>[]{RenderContext.class},
                (proxy, method, args) -> {
                    String name = method.getName();
                    if ("getEmitter".equals(name)) return emitter;
                    if ("isFaceCulled".equals(name)) return Boolean.FALSE;
                    if ("pushTransform".equals(name)) return Boolean.TRUE;
                    if ("hasTransform".equals(name)) return Boolean.FALSE;
                    Class<?> rt = method.getReturnType();
                    if (rt == boolean.class) return Boolean.FALSE;
                    if (rt == int.class) return 0;
                    return null;
                }
        );
    }

    @FunctionalInterface
    private interface ThrowingProbe {
        void run() throws Throwable;
    }

    private static JsonObject runProbe(
            Method disarmAll,
            Class<?> expectedType,
            String expectedMessageSubstring,
            ThrowingProbe action
    ) {
        JsonObject o = new JsonObject();
        try {
            action.run();
            o.addProperty("threw", false);
            o.addProperty("unwrapped", false);
            o.addProperty("exception_class", "");
            o.addProperty("message", "");
            o.addProperty("passed", false);
        } catch (Throwable t) {
            boolean notWrappedInIte = !(t instanceof InvocationTargetException);
            String msg = t.getMessage() != null ? t.getMessage() : "";
            boolean typeOk = expectedType.isInstance(t);
            boolean msgOk = expectedMessageSubstring.isEmpty() || msg.contains(expectedMessageSubstring);
            o.addProperty("threw", true);
            o.addProperty("unwrapped", notWrappedInIte);
            o.addProperty("exception_class", t.getClass().getName());
            o.addProperty("message", msg);
            o.addProperty("passed", notWrappedInIte && typeOk && msgOk);
        } finally {
            try {
                disarmAll.invoke(null);
            } catch (Throwable ignored) {
            }
        }
        return o;
    }

    private static Object invokeBridgeStatic(Method m, Object... args) throws Throwable {
        try {
            return m.invoke(null, args);
        } catch (InvocationTargetException ite) {
            throw ite.getTargetException();
        }
    }

    private static JsonObject executeProbes(Minecraft mc) {
        JsonObject root = new JsonObject();
        try {
            ClassLoader cl = FabricT26ErrorsReproClientMod.class.getClassLoader();
            Class<?> forgeModCls = Class.forName(
                    "io.github.lijiahua1024.rotcennoc.t26errors.ForgeT26ErrorsReproMod", true, cl
            );
            Class<?> bridgeCls = Class.forName(
                    "io.github.lijiahua1024.rotcennoc.kernel.bridge.ArtynisFrapiBridge", true, cl
            );

            Method disarmAll = forgeModCls.getMethod("disarmAll");
            Method requestRefresh = forgeModCls.getMethod("requestRefresh", Object.class);
            Field fThrowBe = forgeModCls.getField("THROW_BE_MODEL_DATA");
            Field fThrowBlockQuads5 = forgeModCls.getField("THROW_BLOCK_QUADS_5");
            Field fThrowItemRts = forgeModCls.getField("THROW_ITEM_RENDER_TYPES");
            Field fThrowItemPasses = forgeModCls.getField("THROW_ITEM_RENDER_PASSES");
            Field fThrowQuadAo = forgeModCls.getField("THROW_QUAD_AO");

            Method mGetCachedModelData = bridgeCls.getMethod("getCachedModelData", Object.class, Object.class);
            Method mRefreshModelData = bridgeCls.getMethod("refreshModelDataOnMainThread", Object.class);
            Method mGetSingleLayer = bridgeCls.getMethod("getSingleForgeRenderLayerOrNull", Object.class);

            Block panel = BuiltInRegistries.BLOCK.get(
                    new ResourceLocation("artynis_forge_t26_errors_repro", "error_panel")
            );
            BlockState state = panel.defaultBlockState();
            BlockPos base = mc.player.blockPosition().above(4);
            MinecraftServer srv = mc.getSingleplayerServer();
            ServerLevel sl = srv != null ? srv.overworld() : null;

            JsonObject probes = new JsonObject();

            // 1. E1: getCachedModelData on main thread when BlockEntity#getModelData() throws
            BlockPos pos1 = base.offset(0, 0, 0);
            if (sl != null) sl.setBlockAndUpdate(pos1, state);
            mc.level.setBlock(pos1, state, 3);
            BlockEntity be1 = mc.level.getBlockEntity(pos1);
            requestRefresh.invoke(null, be1);
            probes.add("e1_get_cached_model_data", runProbe(
                    disarmAll, IllegalStateException.class, "t26_errors_be_modeldata_boom",
                    () -> {
                        fThrowBe.setBoolean(null, true);
                        invokeBridgeStatic(mGetCachedModelData, mc.level, pos1);
                    }
            ));
            mc.level.setBlock(pos1, Blocks.AIR.defaultBlockState(), 3);
            if (sl != null) sl.setBlockAndUpdate(pos1, Blocks.AIR.defaultBlockState());

            // 2. E1: refreshModelDataOnMainThread when BlockEntity#getModelData() throws
            BlockPos pos2 = base.offset(16, 0, 0);
            if (sl != null) sl.setBlockAndUpdate(pos2, state);
            mc.level.setBlock(pos2, state, 3);
            BlockEntity be2 = mc.level.getBlockEntity(pos2);
            requestRefresh.invoke(null, be2);
            probes.add("e1_refresh_model_data", runProbe(
                    disarmAll, IllegalStateException.class, "t26_errors_be_modeldata_boom",
                    () -> {
                        fThrowBe.setBoolean(null, true);
                        invokeBridgeStatic(mRefreshModelData, mc.level);
                    }
            ));
            mc.level.setBlock(pos2, Blocks.AIR.defaultBlockState(), 3);
            if (sl != null) sl.setBlockAndUpdate(pos2, Blocks.AIR.defaultBlockState());

            // 3. E1: getSingleForgeRenderLayerOrNull when ItemBlockRenderTypes.getRenderLayers throws on unregistered BlockState
            Method makeInvalidState = forgeModCls.getMethod("makeUnregisteredProbeBlockState");
            Object invalidState = makeInvalidState.invoke(null);
            probes.add("e1_single_render_layer", runProbe(
                    disarmAll, RuntimeException.class, "",
                    () -> invokeBridgeStatic(mGetSingleLayer, invalidState)
            ));

            Renderer renderer = RendererAccess.INSTANCE.getRenderer();
            BakedModel blockModel = mc.getBlockRenderer().getBlockModel(state);
            FabricBakedModel fbBlockModel = (FabricBakedModel) blockModel;
            ItemStack stack = new ItemStack(panel);
            BakedModel itemModel = mc.getItemRenderer().getModel(stack, mc.level, null, 0);
            FabricBakedModel fbItemModel = (FabricBakedModel) itemModel;

            // 4. E2: emitBlockQuads must propagate 5-arg getQuads exception without emitFallbackVanillaQuads
            probes.add("e2_emit_block_quads", runProbe(
                    disarmAll, IllegalStateException.class, "t26_errors_block_quads5_boom",
                    () -> {
                        fThrowBlockQuads5.setBoolean(null, true);
                        MeshBuilder mb = renderer.meshBuilder();
                        fbBlockModel.emitBlockQuads(
                                mc.level, state, base, () -> RandomSource.create(1L), makeProxyContext(mb.getEmitter())
                        );
                    }
            ));

            // 5. E2: emitItemQuads must propagate item pass getRenderTypes(ItemStack, boolean) exception
            probes.add("e2_emit_item_render_types", runProbe(
                    disarmAll, IllegalStateException.class, "t26_errors_item_rt_boom",
                    () -> {
                        fThrowItemRts.setBoolean(null, true);
                        MeshBuilder mb = renderer.meshBuilder();
                        fbItemModel.emitItemQuads(
                                stack, () -> RandomSource.create(1L), makeProxyContext(mb.getEmitter())
                        );
                    }
            ));

            // 6. E2: emitItemQuads must propagate getRenderPasses(ItemStack, boolean) exception without fallback
            probes.add("e2_emit_item_passes", runProbe(
                    disarmAll, IllegalStateException.class, "t26_errors_item_passes_boom",
                    () -> {
                        fThrowItemPasses.setBoolean(null, true);
                        MeshBuilder mb = renderer.meshBuilder();
                        fbItemModel.emitItemQuads(
                                stack, () -> RandomSource.create(1L), makeProxyContext(mb.getEmitter())
                        );
                    }
            ));

            // 7. E2: emitQuadList must propagate BakedQuad#hasAmbientOcclusion() exception
            probes.add("e2_emit_quad_ao", runProbe(
                    disarmAll, IllegalStateException.class, "t26_errors_quad_ao_boom",
                    () -> {
                        fThrowQuadAo.setBoolean(null, true);
                        MeshBuilder mb = renderer.meshBuilder();
                        fbBlockModel.emitBlockQuads(
                                mc.level, state, base, () -> RandomSource.create(1L), makeProxyContext(mb.getEmitter())
                        );
                    }
            ));

            // Happy-path control: disarmed block & item FRAPI emission must emit expected quads with zero errors
            disarmAll.invoke(null);
            MeshBuilder happyBlockMb = renderer.meshBuilder();
            fbBlockModel.emitBlockQuads(
                    mc.level, state, base, () -> RandomSource.create(1L), makeProxyContext(happyBlockMb.getEmitter())
            );
            AtomicInteger happyBlockQuads = new AtomicInteger();
            happyBlockMb.build().forEach(q -> happyBlockQuads.incrementAndGet());

            MeshBuilder happyItemMb = renderer.meshBuilder();
            fbItemModel.emitItemQuads(
                    stack, () -> RandomSource.create(1L), makeProxyContext(happyItemMb.getEmitter())
            );
            AtomicInteger happyItemQuads = new AtomicInteger();
            happyItemMb.build().forEach(q -> happyItemQuads.incrementAndGet());

            boolean happyOk = happyBlockQuads.get() == 1 && happyItemQuads.get() == 1;
            root.addProperty("happy_block_quads", happyBlockQuads.get());
            root.addProperty("happy_item_quads", happyItemQuads.get());
            root.addProperty("happy_path_ok", happyOk);

            boolean allProbesPassed = happyOk;
            for (String key : probes.keySet()) {
                if (!probes.getAsJsonObject(key).get("passed").getAsBoolean()) {
                    allProbesPassed = false;
                }
            }
            root.addProperty("passed", allProbesPassed);
            root.add("probes", probes);
            LOGGER.info("[T26-ERRORS-AR] passed={} happyOk={} probes={}", allProbesPassed, happyOk, probes);
        } catch (Throwable t) {
            root.addProperty("passed", false);
            root.addProperty("error", t.getClass().getName() + ": " + t.getMessage());
            LOGGER.error("[T26-ERRORS-AR] Unexpected probe failure", t);
        }
        return root;
    }

    private static void writeReportOnce() {
        if (OUT_PATH.isBlank() || !WRITTEN.compareAndSet(false, true)) {
            return;
        }
        JsonObject obj = resultObj;
        if (obj == null) {
            obj = new JsonObject();
            obj.addProperty("passed", false);
            obj.addProperty("error", "Fabric T26 errors probe did not complete before shutdown");
        }
        try {
            Path p = Path.of(OUT_PATH);
            if (p.getParent() != null) Files.createDirectories(p.getParent());
            Files.writeString(p, new GsonBuilder().setPrettyPrinting().create().toJson(obj) + "\n", StandardCharsets.UTF_8);
        } catch (IOException e) {
            LOGGER.error("[T26-ERRORS-AR] Failed writing report", e);
        }
    }
}
