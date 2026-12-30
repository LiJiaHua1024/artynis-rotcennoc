package io.github.lijiahua1024.rotcennoc.b3repro;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.BlockElementFace;
import net.minecraft.client.renderer.block.model.BlockFaceUV;
import net.minecraft.client.renderer.block.model.FaceBakery;
import net.minecraft.client.renderer.block.model.ItemOverrides;
import net.minecraft.client.renderer.block.model.ItemTransforms;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.client.resources.model.BlockModelRotation;
import net.minecraft.client.resources.model.ModelResourceLocation;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.ChunkRenderTypeSet;
import net.minecraftforge.client.event.ModelEvent;
import net.minecraftforge.client.model.IDynamicBakedModel;
import net.minecraftforge.client.model.data.ModelData;
import net.minecraftforge.client.model.data.ModelProperty;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3f;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;

@Mod(ForgeB3ReproMod.MOD_ID)
public final class ForgeB3ReproMod {
    public static final String MOD_ID = "artynis_forge_b3_repro";
    private static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);
    private static final String NOFRAPI_OUT = System.getProperty("artynis.b3.nofrapiOut", "");
    private static final String ITEM_OUT = System.getProperty("artynis.b3.itemOut", "");

    public static final ModelProperty<Integer> PANEL_CODE = new ModelProperty<>();
    public static final ModelProperty<Integer> ENRICHED_CODE = new ModelProperty<>();

    public static final DeferredRegister<Block> BLOCKS = DeferredRegister.create(ForgeRegistries.BLOCKS, MOD_ID);
    public static final DeferredRegister<Item> ITEMS = DeferredRegister.create(ForgeRegistries.ITEMS, MOD_ID);
    public static final DeferredRegister<BlockEntityType<?>> BLOCK_ENTITIES =
            DeferredRegister.create(ForgeRegistries.BLOCK_ENTITY_TYPES, MOD_ID);

    public static final RegistryObject<Block> DYNAMIC_PANEL = BLOCKS.register("dynamic_panel",
            () -> new DynamicPanelBlock(BlockBehaviour.Properties.copy(Blocks.GLASS).noOcclusion()));
    public static final RegistryObject<Item> DYNAMIC_PANEL_ITEM = ITEMS.register("dynamic_panel",
            () -> new BlockItem(DYNAMIC_PANEL.get(), new Item.Properties()));
    public static final RegistryObject<BlockEntityType<PanelBlockEntity>> DYNAMIC_PANEL_BE =
            BLOCK_ENTITIES.register("dynamic_panel_be",
                    () -> BlockEntityType.Builder.of(PanelBlockEntity::new, DYNAMIC_PANEL.get()).build(null));

    private static final AtomicBoolean NOFRAPI_CHECKED = new AtomicBoolean(false);
    private static final AtomicBoolean NOFRAPI_WRITTEN = new AtomicBoolean(false);

    public ForgeB3ReproMod() {
        IEventBus modBus = FMLJavaModLoadingContext.get().getModEventBus();
        BLOCKS.register(modBus);
        ITEMS.register(modBus);
        BLOCK_ENTITIES.register(modBus);
        DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> ClientInit.init(modBus));
        if (!NOFRAPI_OUT.isBlank()) {
            MinecraftForge.EVENT_BUS.addListener(this::onServerTickNoFrapi);
        }
    }

    private void onServerTickNoFrapi(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || NOFRAPI_CHECKED.get()) {
            return;
        }
        MinecraftServer server = event.getServer();
        if (!server.isDedicatedServer()) {
            return;
        }
        if (!NOFRAPI_CHECKED.compareAndSet(false, true)) {
            return;
        }
        writeNoFrapiReport("server", null);
    }

    public static final class DynamicPanelBlock extends Block implements EntityBlock {
        public DynamicPanelBlock(Properties props) {
            super(props);
        }

        @Override
        public @Nullable BlockEntity newBlockEntity(@NotNull BlockPos pos, @NotNull BlockState state) {
            return new PanelBlockEntity(pos, state);
        }
    }

    public static final class PanelBlockEntity extends BlockEntity {
        private volatile int code = 42;

        public PanelBlockEntity(BlockPos pos, BlockState state) {
            super(DYNAMIC_PANEL_BE.get(), pos, state);
        }

        public int getCode() {
            return this.code;
        }

        public void updateCodeForProbe(int nextCode) {
            this.code = nextCode;
            this.requestModelDataUpdate();
        }

        @Override
        public @NotNull ModelData getModelData() {
            return ModelData.builder().with(PANEL_CODE, this.code).build();
        }
    }

    private static void writeNoFrapiReport(String side, BakedModel clientModel) {
        if (NOFRAPI_OUT.isBlank() || !NOFRAPI_WRITTEN.compareAndSet(false, true)) {
            return;
        }
        ClassLoader cl = ForgeB3ReproMod.class.getClassLoader();
        boolean frapiResourcePresent = cl.getResource("net/fabricmc/fabric/api/renderer/v1/render/RenderContext.class") != null;
        boolean modelReflectOk = true;
        boolean bridgeReflectOk = false;
        boolean bridgeReportsFrapiAvailable = true;
        boolean bridgeVanillaAdapter = false;
        String error = "";

        try {
            if (clientModel != null) {
                Method[] dm = clientModel.getClass().getDeclaredMethods();
                Class<?> sc = clientModel.getClass().getSuperclass();
                Method[] sdm = sc != null ? sc.getDeclaredMethods() : new Method[0];
                Method[] pm = clientModel.getClass().getMethods();
                modelReflectOk = dm != null && (dm.length > 0 || sdm.length > 0) && pm.length > 0;
            }
            Class<?> bridgeCls = Class.forName(
                    "io.github.lijiahua1024.rotcennoc.kernel.bridge.ArtynisFrapiBridge", true, cl
            );
            Method[] bMethods = bridgeCls.getDeclaredMethods();
            bridgeReflectOk = bMethods.length > 0;
            Method mAvail = bridgeCls.getMethod("isFrapiAvailable");
            bridgeReportsFrapiAvailable = (Boolean) mAvail.invoke(null);
            if (clientModel != null) {
                Method mIsVanilla = bridgeCls.getMethod("isVanillaAdapter", Object.class);
                bridgeVanillaAdapter = (Boolean) mIsVanilla.invoke(null, clientModel);
            } else {
                bridgeVanillaAdapter = true;
            }
        } catch (Throwable t) {
            error = t.getClass().getName() + ": " + t.getMessage();
            LOGGER.error("[B3-NOFRAPI] Reflection/bridge check failed", t);
        }

        boolean passed = !frapiResourcePresent
                && modelReflectOk
                && bridgeReflectOk
                && !bridgeReportsFrapiAvailable
                && bridgeVanillaAdapter
                && error.isEmpty();

        JsonObject obj = new JsonObject();
        obj.addProperty("passed", passed);
        obj.addProperty("side", side);
        obj.addProperty("frapi_resource_present", frapiResourcePresent);
        obj.addProperty("model_reflect_ok", modelReflectOk);
        obj.addProperty("bridge_reflect_ok", bridgeReflectOk);
        obj.addProperty("bridge_reports_frapi_available", bridgeReportsFrapiAvailable);
        obj.addProperty("bridge_is_vanilla_adapter", bridgeVanillaAdapter);
        obj.addProperty("error", error);

        try {
            Path p = Path.of(NOFRAPI_OUT);
            if (p.getParent() != null) {
                Files.createDirectories(p.getParent());
            }
            Files.writeString(p, new GsonBuilder().setPrettyPrinting().create().toJson(obj) + "\n", StandardCharsets.UTF_8);
        } catch (IOException e) {
            LOGGER.error("[B3-NOFRAPI] Failed writing report", e);
        }
    }

    public static final class ClientInit {
        private static final AtomicBoolean ITEM_CHECKED = new AtomicBoolean(false);
        private static final AtomicBoolean ITEM_WRITTEN = new AtomicBoolean(false);
        private static volatile boolean ITEM_PROBE_ACTIVE = false;
        private static final List<String> ITEM_GET_RENDER_TYPES_CALLERS = new CopyOnWriteArrayList<>();
        private static int clientWorldTicks = 0;
        private static int itemWorldTicks = 0;

        public static void init(IEventBus modBus) {
            modBus.addListener(ClientInit::onModifyBakingResult);
            if (!NOFRAPI_OUT.isBlank()) {
                MinecraftForge.EVENT_BUS.addListener(ClientInit::onClientTickNoFrapi);
            }
            if (!ITEM_OUT.isBlank()) {
                MinecraftForge.EVENT_BUS.addListener(ClientInit::onClientTickItemLayers);
            }
        }

        private static void onModifyBakingResult(ModelEvent.ModifyBakingResult event) {
            Map<ResourceLocation, BakedModel> models = event.getModels();
            int wrapped = 0;
            for (Map.Entry<ResourceLocation, BakedModel> e : models.entrySet()) {
                ResourceLocation key = e.getKey();
                if (MOD_ID.equals(key.getNamespace()) && key.getPath().startsWith("dynamic_panel")) {
                    e.setValue(new ConcretePanelBakedModel(e.getValue()));
                    wrapped++;
                }
            }
            ModelResourceLocation blockMrl = new ModelResourceLocation(new ResourceLocation(MOD_ID, "dynamic_panel"), "");
            ModelResourceLocation itemMrl = new ModelResourceLocation(new ResourceLocation(MOD_ID, "dynamic_panel"), "inventory");
            for (ModelResourceLocation mrl : List.of(blockMrl, itemMrl)) {
                BakedModel existing = models.get(mrl);
                if (existing != null && !(existing instanceof ConcretePanelBakedModel)) {
                    models.put(mrl, new ConcretePanelBakedModel(existing));
                    wrapped++;
                }
            }
            LOGGER.info("[B3-FORGE] Wrapped {} baked model entry(ies) for dynamic_panel", wrapped);
        }

        private static void onClientTickNoFrapi(TickEvent.ClientTickEvent event) {
            if (event.phase != TickEvent.Phase.END || NOFRAPI_CHECKED.get()) {
                return;
            }
            Minecraft mc = Minecraft.getInstance();
            if (mc.level == null || mc.player == null) {
                return;
            }
            clientWorldTicks++;
            if (clientWorldTicks < 6) {
                return;
            }
            if (!NOFRAPI_CHECKED.compareAndSet(false, true)) {
                return;
            }
            BakedModel model = mc.getBlockRenderer().getBlockModel(DYNAMIC_PANEL.get().defaultBlockState());
            writeNoFrapiReport("client", model);
        }

        private static void onClientTickItemLayers(TickEvent.ClientTickEvent event) {
            if (event.phase != TickEvent.Phase.END || ITEM_CHECKED.get()) {
                return;
            }
            Minecraft mc = Minecraft.getInstance();
            if (mc.level == null || mc.player == null) {
                return;
            }
            itemWorldTicks++;
            if (itemWorldTicks < 6) {
                return;
            }
            if (!ITEM_CHECKED.compareAndSet(false, true)) {
                return;
            }
            runItemLayerProbe(mc);
        }

        static void recordItemRenderTypeCall(RenderType rt, boolean fabulous) {
            if (ITEM_PROBE_ACTIVE) {
                ITEM_GET_RENDER_TYPES_CALLERS.add(
                        normalizeRenderType(rt) + "|fabulous=" + fabulous + "|" + findDirectCaller()
                );
            }
        }

        private static void runItemLayerProbe(Minecraft mc) {
            if (ITEM_OUT.isBlank() || !ITEM_WRITTEN.compareAndSet(false, true)) {
                return;
            }
            JsonObject obj = new JsonObject();
            String error = "";
            RecordingMultiBufferSource buf = new RecordingMultiBufferSource();
            String modelClass = "";
            String isVanillaOutside = "absent";
            List<String> callersSnapshot = List.of();
            try {
                ItemStack stack = new ItemStack(DYNAMIC_PANEL_ITEM.get());
                BakedModel itemModel = mc.getItemRenderer().getModel(stack, mc.level, null, 0);
                modelClass = itemModel.getClass().getName();
                try {
                    Method m = itemModel.getClass().getMethod("isVanillaAdapter");
                    Object val = m.invoke(itemModel);
                    isVanillaOutside = String.valueOf(val);
                } catch (NoSuchMethodException ignored) {
                    isVanillaOutside = "absent";
                }

                ITEM_GET_RENDER_TYPES_CALLERS.clear();
                ITEM_PROBE_ACTIVE = true;
                try {
                    mc.getItemRenderer().render(
                            stack,
                            ItemDisplayContext.GUI,
                            false,
                            new PoseStack(),
                            buf,
                            15728880,
                            OverlayTexture.NO_OVERLAY,
                            itemModel
                    );
                } finally {
                    ITEM_PROBE_ACTIVE = false;
                }
                callersSnapshot = new ArrayList<>(ITEM_GET_RENDER_TYPES_CALLERS);
            } catch (Throwable t) {
                error = t.getClass().getName() + ": " + t.getMessage();
                LOGGER.error("[B3-ITEM] Item render-layer probe failed", t);
            }

            boolean passed = error.isEmpty() && buf.totalVertices > 0 && !buf.renderTypeNames.isEmpty();
            obj.addProperty("passed", passed);
            obj.addProperty("model_class", modelClass);
            obj.addProperty("is_vanilla_adapter_outside_render", isVanillaOutside);
            JsonArray rtArr = new JsonArray();
            buf.renderTypeNames.forEach(rtArr::add);
            obj.add("render_types", rtArr);
            obj.addProperty("vertex_count", buf.totalVertices);
            obj.addProperty("get_render_types_call_count", callersSnapshot.size());
            JsonArray callersArr = new JsonArray();
            callersSnapshot.forEach(callersArr::add);
            obj.add("get_render_types_callers", callersArr);
            obj.addProperty("error", error);

            LOGGER.info("[B3-ITEM] passed={} renderTypes={} vertices={} getRenderTypesCalls={} callers={} isVanillaOutside={}",
                    passed, buf.renderTypeNames, buf.totalVertices, callersSnapshot.size(), callersSnapshot, isVanillaOutside);

            try {
                Path p = Path.of(ITEM_OUT);
                if (p.getParent() != null) {
                    Files.createDirectories(p.getParent());
                }
                Files.writeString(p, new GsonBuilder().setPrettyPrinting().create().toJson(obj) + "\n", StandardCharsets.UTF_8);
            } catch (IOException e) {
                LOGGER.error("[B3-ITEM] Failed writing item layer report", e);
            }
        }

        private static String normalizeRenderType(RenderType rt) {
            String raw = rt.toString();
            String typeName = raw;
            if (raw.startsWith("RenderType[")) {
                int colon = raw.indexOf(':', 11);
                int end = raw.indexOf(']', 11);
                int cut = (colon > 0 && (end < 0 || colon < end)) ? colon : end;
                if (cut > 11) {
                    typeName = raw.substring(11, cut);
                }
            }
            String texture = "";
            int texStart = raw.indexOf("texture[Optional[");
            if (texStart >= 0) {
                int valStart = texStart + "texture[Optional[".length();
                int valEnd = raw.indexOf(']', valStart);
                if (valEnd > valStart) {
                    texture = raw.substring(valStart, valEnd);
                }
            }
            return texture.isEmpty() ? typeName : typeName + "|" + texture;
        }

        private static String findDirectCaller() {
            StackTraceElement[] trace = Thread.currentThread().getStackTrace();
            for (StackTraceElement el : trace) {
                String cn = el.getClassName();
                if (cn.equals(Thread.class.getName())
                        || cn.startsWith(ForgeB3ReproMod.class.getName())
                        || cn.startsWith("java.lang.reflect.")
                        || cn.startsWith("jdk.internal.reflect.")
                        || cn.startsWith("java.lang.invoke.")) {
                    continue;
                }
                return cn + "#" + el.getMethodName();
            }
            return "<unknown>";
        }

        private static final class RecordingMultiBufferSource implements MultiBufferSource {
            final List<String> renderTypeNames = new ArrayList<>();
            int totalVertices = 0;

            @Override
            public VertexConsumer getBuffer(RenderType rt) {
                renderTypeNames.add(normalizeRenderType(rt));
                return new VertexConsumer() {
                    @Override public VertexConsumer vertex(double x, double y, double z) { return this; }
                    @Override public VertexConsumer color(int r, int g, int b, int a) { return this; }
                    @Override public VertexConsumer uv(float u, float v) { return this; }
                    @Override public VertexConsumer overlayCoords(int u, int v) { return this; }
                    @Override public VertexConsumer uv2(int u, int v) { return this; }
                    @Override public VertexConsumer normal(float x, float y, float z) { return this; }
                    @Override public void endVertex() { totalVertices++; }
                    @Override public void defaultColor(int r, int g, int b, int a) {}
                    @Override public void unsetDefaultColor() {}
                };
            }
        }
    }

    public static abstract class AbstractPanelBakedModel implements IDynamicBakedModel {
        private static final ChunkRenderTypeSet MULTI_LAYERS =
                ChunkRenderTypeSet.of(RenderType.cutout(), RenderType.translucent());

        protected final BakedModel delegate;
        private volatile BakedModel pass0;
        private volatile BakedModel pass1;

        protected AbstractPanelBakedModel(BakedModel delegate) {
            this.delegate = delegate;
        }

        protected static BakedQuad makeSingleQuad(
                TextureAtlasSprite sprite, Direction face, Direction cullFace, int tintIndex, boolean hasAo
        ) {
            FaceBakery bakery = new FaceBakery();
            BlockElementFace bef = new BlockElementFace(
                    cullFace, tintIndex, "", new BlockFaceUV(new float[]{0.0F, 0.0F, 16.0F, 16.0F}, 0)
            );
            BakedQuad base = bakery.bakeQuad(
                    new Vector3f(0.0F, 0.0F, 0.0F),
                    new Vector3f(16.0F, 16.0F, 16.0F),
                    bef,
                    sprite,
                    face,
                    BlockModelRotation.X0_Y0,
                    null,
                    true,
                    new ResourceLocation(MOD_ID, "dynamic_panel")
            );
            return new BakedQuad(base.getVertices(), tintIndex, base.getDirection(), base.getSprite(), base.isShade(), hasAo);
        }

        @Override
        public @NotNull ModelData getModelData(
                @NotNull BlockAndTintGetter level,
                @NotNull BlockPos pos,
                @NotNull BlockState state,
                @NotNull ModelData modelData
        ) {
            Integer code = modelData.get(PANEL_CODE);
            if (code == null && level.getBlockEntity(pos) instanceof PanelBlockEntity pbe) {
                code = pbe.getCode();
            }
            int base = (code != null) ? code : 0;
            return modelData.derive().with(ENRICHED_CODE, base * 10 + 7).build();
        }

        @Override
        public @NotNull ChunkRenderTypeSet getRenderTypes(
                @NotNull BlockState state, @NotNull RandomSource rand, @NotNull ModelData data
        ) {
            return MULTI_LAYERS;
        }

        @Override
        public boolean useAmbientOcclusion(BlockState state, RenderType renderType) {
            return renderType == RenderType.cutout();
        }

        @Override
        public @NotNull List<BakedQuad> getQuads(
                @Nullable BlockState state,
                @Nullable Direction side,
                @NotNull RandomSource rand,
                @NotNull ModelData extraData,
                @Nullable RenderType renderType
        ) {
            Integer enriched = extraData.get(ENRICHED_CODE);
            int baseTint = (enriched != null) ? enriched : 7;
            TextureAtlasSprite sprite = getParticleIcon();
            if (renderType == RenderType.cutout()) {
                if (side == Direction.UP) {
                    return List.of(makeSingleQuad(sprite, Direction.UP, Direction.UP, baseTint, true));
                }
                return Collections.emptyList();
            }
            if (renderType == RenderType.translucent()) {
                if (side == null) {
                    return List.of(makeSingleQuad(sprite, Direction.SOUTH, null, baseTint + 1, false));
                }
                return Collections.emptyList();
            }
            if (renderType == RenderType.tripwire()) {
                if (side == Direction.NORTH) {
                    return List.of(makeSingleQuad(sprite, Direction.NORTH, Direction.NORTH, 999, true));
                }
                return Collections.emptyList();
            }
            return Collections.emptyList();
        }

        @Override
        public List<BakedModel> getRenderPasses(ItemStack itemStack, boolean fabulous) {
            if (pass0 == null || pass1 == null) {
                TextureAtlasSprite sprite = getParticleIcon();
                pass0 = new SinglePassItemBakedModel(
                        delegate, makeSingleQuad(sprite, Direction.UP, Direction.UP, 101, true), RenderType.solid()
                );
                pass1 = new SinglePassItemBakedModel(
                        delegate, makeSingleQuad(sprite, Direction.SOUTH, null, 202, false), RenderType.translucent()
                );
            }
            return List.of(pass0, pass1);
        }

        @Override public boolean useAmbientOcclusion() { return true; }
        @Override public boolean isGui3d() { return true; }
        @Override public boolean usesBlockLight() { return true; }
        @Override public boolean isCustomRenderer() { return false; }
        @Override public @NotNull TextureAtlasSprite getParticleIcon() { return delegate.getParticleIcon(); }
        @Override public @NotNull ItemOverrides getOverrides() { return ItemOverrides.EMPTY; }
        @Override public @NotNull ItemTransforms getTransforms() { return delegate.getTransforms(); }
    }

    public static final class ConcretePanelBakedModel extends AbstractPanelBakedModel {
        public ConcretePanelBakedModel(BakedModel delegate) {
            super(delegate);
        }
    }

    public static final class SinglePassItemBakedModel implements BakedModel {
        private final BakedModel delegate;
        private final BakedQuad quad;
        private final RenderType itemRenderType;

        public SinglePassItemBakedModel(BakedModel delegate, BakedQuad quad, RenderType itemRenderType) {
            this.delegate = delegate;
            this.quad = quad;
            this.itemRenderType = itemRenderType;
        }

        @Override
        public @NotNull List<BakedQuad> getQuads(@Nullable BlockState state, @Nullable Direction side, @NotNull RandomSource rand) {
            if (side == quad.getDirection() && quad.getDirection() == Direction.UP) {
                return List.of(quad);
            }
            if (side == null && quad.getDirection() == Direction.SOUTH) {
                return List.of(quad);
            }
            return Collections.emptyList();
        }

        @Override
        public @NotNull List<RenderType> getRenderTypes(@NotNull ItemStack itemStack, boolean fabulous) {
            ClientInit.recordItemRenderTypeCall(itemRenderType, fabulous);
            return List.of(itemRenderType);
        }

        @Override public boolean useAmbientOcclusion() { return true; }
        @Override public boolean isGui3d() { return true; }
        @Override public boolean usesBlockLight() { return true; }
        @Override public boolean isCustomRenderer() { return false; }
        @Override public @NotNull TextureAtlasSprite getParticleIcon() { return delegate.getParticleIcon(); }
        @Override public @NotNull ItemOverrides getOverrides() { return ItemOverrides.EMPTY; }
        @Override public @NotNull ItemTransforms getTransforms() { return delegate.getTransforms(); }
    }
}
