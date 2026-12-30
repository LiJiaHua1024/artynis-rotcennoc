package io.github.lijiahua1024.rotcennoc.t26errors;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.ReportedException;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.ItemBlockRenderTypes;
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
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.ChunkPos;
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
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

@Mod(ForgeT26ErrorsReproMod.MOD_ID)
public final class ForgeT26ErrorsReproMod {
    public static final String MOD_ID = "artynis_forge_t26_errors_repro";
    private static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);
    private static final String REAL_FORGE_OUT = System.getProperty("artynis.t26errors.realForgeOut", "");

    public static final ModelProperty<Integer> PANEL_PROP = new ModelProperty<>();

    public static volatile boolean THROW_BE_MODEL_DATA = false;
    public static volatile boolean THROW_BLOCK_QUADS_5 = false;
    public static volatile boolean THROW_ITEM_RENDER_TYPES = false;
    public static volatile boolean THROW_ITEM_RENDER_PASSES = false;
    public static volatile boolean THROW_QUAD_AO = false;

    public static final DeferredRegister<Block> BLOCKS = DeferredRegister.create(ForgeRegistries.BLOCKS, MOD_ID);
    public static final DeferredRegister<Item> ITEMS = DeferredRegister.create(ForgeRegistries.ITEMS, MOD_ID);
    public static final DeferredRegister<BlockEntityType<?>> BLOCK_ENTITIES =
            DeferredRegister.create(ForgeRegistries.BLOCK_ENTITY_TYPES, MOD_ID);

    public static final RegistryObject<Block> ERROR_PANEL = BLOCKS.register("error_panel",
            () -> new ErrorPanelBlock(BlockBehaviour.Properties.copy(Blocks.GLASS).noOcclusion()));
    public static final RegistryObject<Item> ERROR_PANEL_ITEM = ITEMS.register("error_panel",
            () -> new BlockItem(ERROR_PANEL.get(), new Item.Properties()));
    public static final RegistryObject<BlockEntityType<ErrorPanelBlockEntity>> ERROR_PANEL_BE =
            BLOCK_ENTITIES.register("error_panel_be",
                    () -> BlockEntityType.Builder.of(ErrorPanelBlockEntity::new, ERROR_PANEL.get()).build(null));

    public ForgeT26ErrorsReproMod() {
        IEventBus modBus = FMLJavaModLoadingContext.get().getModEventBus();
        BLOCKS.register(modBus);
        ITEMS.register(modBus);
        BLOCK_ENTITIES.register(modBus);
        DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> ClientInit.init(modBus));
    }

    public static void disarmAll() {
        THROW_BE_MODEL_DATA = false;
        THROW_BLOCK_QUADS_5 = false;
        THROW_ITEM_RENDER_TYPES = false;
        THROW_ITEM_RENDER_PASSES = false;
        THROW_QUAD_AO = false;
    }

    public static void requestRefresh(Object blockEntityObj) {
        if (blockEntityObj instanceof BlockEntity be) {
            be.requestModelDataUpdate();
        }
    }

    public static BlockState makeUnregisteredProbeBlockState() {
        try {
            Class<?> unsafeCls = Class.forName("sun.misc.Unsafe");
            java.lang.reflect.Field fUnsafe = unsafeCls.getDeclaredField("theUnsafe");
            fUnsafe.setAccessible(true);
            Object unsafe = fUnsafe.get(null);
            java.lang.reflect.Method alloc = unsafeCls.getMethod("allocateInstance", Class.class);
            return (BlockState) alloc.invoke(unsafe, BlockState.class);
        } catch (ReflectiveOperationException e) {
            throw new RuntimeException("Failed to allocate unregistered BlockState probe", e);
        }
    }

    public static final class ErrorPanelBlock extends Block implements EntityBlock {
        public ErrorPanelBlock(Properties props) {
            super(props);
        }

        @Override
        public @Nullable BlockEntity newBlockEntity(@NotNull BlockPos pos, @NotNull BlockState state) {
            return new ErrorPanelBlockEntity(pos, state);
        }
    }

    public static final class ErrorPanelBlockEntity extends BlockEntity {
        public ErrorPanelBlockEntity(BlockPos pos, BlockState state) {
            super(ERROR_PANEL_BE.get(), pos, state);
        }

        @Override
        public @NotNull ModelData getModelData() {
            if (THROW_BE_MODEL_DATA) {
                throw new IllegalStateException("t26_errors_be_modeldata_boom");
            }
            return ModelData.builder().with(PANEL_PROP, 26).build();
        }
    }

    public static final class ClientInit {
        private static final AtomicBoolean EXECUTED = new AtomicBoolean(false);
        private static final AtomicBoolean WRITTEN = new AtomicBoolean(false);
        private static int ticks = 0;
        private static volatile JsonObject reportObj;

        public static void init(IEventBus modBus) {
            modBus.addListener(ClientInit::onModifyBakingResult);
            if (!REAL_FORGE_OUT.isBlank()) {
                Runtime.getRuntime().addShutdownHook(new Thread(ClientInit::writeReportOnce, "t26-errors-forge-report"));
                MinecraftForge.EVENT_BUS.addListener(ClientInit::onClientTickRealForge);
            }
        }

        private static void onModifyBakingResult(ModelEvent.ModifyBakingResult event) {
            Map<ResourceLocation, BakedModel> models = event.getModels();
            for (Map.Entry<ResourceLocation, BakedModel> e : models.entrySet()) {
                ResourceLocation key = e.getKey();
                if (MOD_ID.equals(key.getNamespace()) && key.getPath().startsWith("error_panel")) {
                    e.setValue(new ConcreteErrorProbeBakedModel(e.getValue()));
                }
            }
            ModelResourceLocation blockMrl = new ModelResourceLocation(new ResourceLocation(MOD_ID, "error_panel"), "");
            ModelResourceLocation itemMrl = new ModelResourceLocation(new ResourceLocation(MOD_ID, "error_panel"), "inventory");
            for (ModelResourceLocation mrl : List.of(blockMrl, itemMrl)) {
                BakedModel existing = models.get(mrl);
                if (existing != null && !(existing instanceof ConcreteErrorProbeBakedModel)) {
                    models.put(mrl, new ConcreteErrorProbeBakedModel(existing));
                }
            }
        }

        private static void onClientTickRealForge(TickEvent.ClientTickEvent event) {
            if (event.phase != TickEvent.Phase.END || EXECUTED.get()) {
                return;
            }
            Minecraft mc = Minecraft.getInstance();
            if (mc.level == null || mc.player == null) {
                return;
            }
            ticks++;
            if (ticks < 8) {
                return;
            }
            if (!EXECUTED.compareAndSet(false, true)) {
                return;
            }
            reportObj = runRealForgeGroundTruthProbes(mc);
            writeReportOnce();
        }

        private static JsonObject recordOutcome(Runnable action) {
            JsonObject o = new JsonObject();
            try {
                action.run();
                o.addProperty("threw", false);
                o.addProperty("exception_class", "");
                o.addProperty("message", "");
            } catch (Throwable t) {
                Throwable unwrapped = (t instanceof ReportedException re && re.getCause() != null) ? re.getCause() : t;
                o.addProperty("threw", true);
                o.addProperty("exception_class", unwrapped.getClass().getName());
                o.addProperty("message", unwrapped.getMessage() != null ? unwrapped.getMessage() : "");
            } finally {
                disarmAll();
            }
            return o;
        }

        private static JsonObject runRealForgeGroundTruthProbes(Minecraft mc) {
            JsonObject root = new JsonObject();
            JsonObject probes = new JsonObject();
            Block panel = ERROR_PANEL.get();
            BlockState state = panel.defaultBlockState();
            BlockPos base = mc.player.blockPosition().above(4);
            MinecraftServer srv = mc.getSingleplayerServer();
            ServerLevel sl = srv != null ? srv.overworld() : null;

            // 1. ModelDataManager#getAt(BlockPos) when BlockEntity#getModelData throws
            BlockPos pos1 = base.offset(0, 0, 0);
            if (sl != null) sl.setBlockAndUpdate(pos1, state);
            mc.level.setBlock(pos1, state, 3);
            BlockEntity be1 = mc.level.getBlockEntity(pos1);
            if (be1 != null) be1.requestModelDataUpdate();
            probes.add("e1_get_cached_model_data", recordOutcome(() -> {
                THROW_BE_MODEL_DATA = true;
                mc.level.getModelDataManager().getAt(pos1);
            }));
            mc.level.setBlock(pos1, Blocks.AIR.defaultBlockState(), 3);
            if (sl != null) sl.setBlockAndUpdate(pos1, Blocks.AIR.defaultBlockState());

            // 2. ModelDataManager#getAt(ChunkPos) refresh when BlockEntity#getModelData throws
            BlockPos pos2 = base.offset(16, 0, 0);
            if (sl != null) sl.setBlockAndUpdate(pos2, state);
            mc.level.setBlock(pos2, state, 3);
            BlockEntity be2 = mc.level.getBlockEntity(pos2);
            if (be2 != null) be2.requestModelDataUpdate();
            probes.add("e1_refresh_model_data", recordOutcome(() -> {
                THROW_BE_MODEL_DATA = true;
                mc.level.getModelDataManager().getAt(new ChunkPos(pos2));
            }));
            mc.level.setBlock(pos2, Blocks.AIR.defaultBlockState(), 3);
            if (sl != null) sl.setBlockAndUpdate(pos2, Blocks.AIR.defaultBlockState());

            // 3. ItemBlockRenderTypes#getRenderLayers on unregistered BlockState (owner == null)
            BlockState invalidState = makeUnregisteredProbeBlockState();
            probes.add("e1_single_render_layer", recordOutcome(() ->
                    ItemBlockRenderTypes.getRenderLayers(invalidState)
            ));

            BakedModel blockModel = mc.getBlockRenderer().getBlockModel(state);
            ItemStack itemStack = new ItemStack(ERROR_PANEL_ITEM.get());
            BakedModel itemModel = mc.getItemRenderer().getModel(itemStack, mc.level, null, 0);

            // 4. 5-arg BakedModel#getQuads throwing during block tessellation
            probes.add("e2_emit_block_quads", recordOutcome(() -> {
                THROW_BLOCK_QUADS_5 = true;
                mc.getBlockRenderer().getModelRenderer().tesselateBlock(
                        mc.level, blockModel, state, base, new PoseStack(), new NoopVertexConsumer(),
                        false, RandomSource.create(1L), 1L, OverlayTexture.NO_OVERLAY, ModelData.EMPTY, RenderType.cutout()
                );
            }));

            // 5. Item pass getRenderTypes(ItemStack, boolean) throwing
            probes.add("e2_emit_item_render_types", recordOutcome(() -> {
                THROW_ITEM_RENDER_TYPES = true;
                mc.getItemRenderer().render(
                        itemStack, ItemDisplayContext.GUI, false, new PoseStack(), new NoopBufferSource(),
                        15728880, OverlayTexture.NO_OVERLAY, itemModel
                );
            }));

            // 6. Item getRenderPasses(ItemStack, boolean) throwing
            probes.add("e2_emit_item_passes", recordOutcome(() -> {
                THROW_ITEM_RENDER_PASSES = true;
                mc.getItemRenderer().render(
                        itemStack, ItemDisplayContext.GUI, false, new PoseStack(), new NoopBufferSource(),
                        15728880, OverlayTexture.NO_OVERLAY, itemModel
                );
            }));

            // 7. BakedQuad#hasAmbientOcclusion() throwing during AO block tessellation
            probes.add("e2_emit_quad_ao", recordOutcome(() -> {
                THROW_QUAD_AO = true;
                mc.getBlockRenderer().getModelRenderer().tesselateWithAO(
                        mc.level, blockModel, state, base, new PoseStack(), new NoopVertexConsumer(),
                        false, RandomSource.create(1L), 1L, OverlayTexture.NO_OVERLAY, ModelData.EMPTY, RenderType.cutout()
                );
            }));

            boolean allThrew = true;
            for (String key : probes.keySet()) {
                JsonObject p = probes.getAsJsonObject(key);
                if (!p.get("threw").getAsBoolean()) {
                    allThrew = false;
                }
            }
            root.addProperty("passed", allThrew);
            root.add("probes", probes);
            LOGGER.info("[T26-ERRORS-FORGE] passed={} probes={}", allThrew, probes);
            return root;
        }

        private static void writeReportOnce() {
            if (REAL_FORGE_OUT.isBlank() || !WRITTEN.compareAndSet(false, true)) {
                return;
            }
            JsonObject obj = reportObj;
            if (obj == null) {
                obj = new JsonObject();
                obj.addProperty("passed", false);
                obj.addProperty("error", "Real Forge T26 errors probe did not complete before shutdown");
            }
            try {
                Path p = Path.of(REAL_FORGE_OUT);
                if (p.getParent() != null) Files.createDirectories(p.getParent());
                Files.writeString(p, new GsonBuilder().setPrettyPrinting().create().toJson(obj) + "\n", StandardCharsets.UTF_8);
            } catch (IOException e) {
                LOGGER.error("[T26-ERRORS-FORGE] Failed writing report", e);
            }
        }
    }

    public static abstract class AbstractErrorProbeBakedModel implements IDynamicBakedModel {
        private static final ChunkRenderTypeSet LAYERS = ChunkRenderTypeSet.of(RenderType.cutout());
        protected final BakedModel delegate;
        private volatile BakedModel itemPass;

        protected AbstractErrorProbeBakedModel(BakedModel delegate) {
            this.delegate = delegate;
        }

        protected BakedQuad buildQuad(Direction face, int tint, boolean throwingAo) {
            TextureAtlasSprite sprite = getParticleIcon();
            FaceBakery bakery = new FaceBakery();
            BlockElementFace bef = new BlockElementFace(
                    face, tint, "", new BlockFaceUV(new float[]{0.0F, 0.0F, 16.0F, 16.0F}, 0)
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
                    new ResourceLocation(MOD_ID, "error_panel")
            );
            if (throwingAo) {
                return new ThrowingAoBakedQuad(base.getVertices(), tint, base.getDirection(), base.getSprite(), base.isShade());
            }
            return new BakedQuad(base.getVertices(), tint, base.getDirection(), base.getSprite(), base.isShade(), true);
        }

        @Override
        public @NotNull List<BakedQuad> getQuads(@Nullable BlockState state, @Nullable Direction side, @NotNull RandomSource rand) {
            // Non-throwing 3-arg vanilla fallback quads so any silent fallback to 3-arg getQuads is immediately caught
            return delegate.getQuads(state, side, rand);
        }

        @Override
        public @NotNull ChunkRenderTypeSet getRenderTypes(
                @NotNull BlockState state, @NotNull RandomSource rand, @NotNull ModelData data
        ) {
            return LAYERS;
        }

        @Override
        public boolean useAmbientOcclusion(BlockState state, RenderType renderType) {
            return true;
        }

        @Override
        public @NotNull List<BakedQuad> getQuads(
                @Nullable BlockState state,
                @Nullable Direction side,
                @NotNull RandomSource rand,
                @NotNull ModelData extraData,
                @Nullable RenderType renderType
        ) {
            if (THROW_BLOCK_QUADS_5) {
                throw new IllegalStateException("t26_errors_block_quads5_boom");
            }
            if (side == Direction.UP) {
                return List.of(buildQuad(Direction.UP, 260, THROW_QUAD_AO));
            }
            return Collections.emptyList();
        }

        @Override
        public List<BakedModel> getRenderPasses(ItemStack itemStack, boolean fabulous) {
            if (THROW_ITEM_RENDER_PASSES) {
                throw new IllegalStateException("t26_errors_item_passes_boom");
            }
            if (itemPass == null) {
                itemPass = new ErrorItemPassBakedModel(delegate, buildQuad(Direction.UP, 261, false));
            }
            return List.of(itemPass);
        }

        @Override public boolean useAmbientOcclusion() { return true; }
        @Override public boolean isGui3d() { return true; }
        @Override public boolean usesBlockLight() { return true; }
        @Override public boolean isCustomRenderer() { return false; }
        @Override public @NotNull TextureAtlasSprite getParticleIcon() { return delegate.getParticleIcon(); }
        @Override public @NotNull ItemOverrides getOverrides() { return ItemOverrides.EMPTY; }
        @Override public @NotNull ItemTransforms getTransforms() { return delegate.getTransforms(); }
    }

    public static final class ConcreteErrorProbeBakedModel extends AbstractErrorProbeBakedModel {
        public ConcreteErrorProbeBakedModel(BakedModel delegate) {
            super(delegate);
        }
    }

    public static final class ThrowingAoBakedQuad extends BakedQuad {
        public ThrowingAoBakedQuad(int[] vertices, int tintIndex, Direction direction, TextureAtlasSprite sprite, boolean shade) {
            super(vertices, tintIndex, direction, sprite, shade, true);
        }

        @Override
        public boolean hasAmbientOcclusion() {
            throw new IllegalStateException("t26_errors_quad_ao_boom");
        }
    }

    public static final class ErrorItemPassBakedModel implements BakedModel {
        private final BakedModel delegate;
        private final BakedQuad quad;

        public ErrorItemPassBakedModel(BakedModel delegate, BakedQuad quad) {
            this.delegate = delegate;
            this.quad = quad;
        }

        @Override
        public @NotNull List<BakedQuad> getQuads(@Nullable BlockState state, @Nullable Direction side, @NotNull RandomSource rand) {
            return side == Direction.UP ? List.of(quad) : Collections.emptyList();
        }

        @Override
        public @NotNull List<RenderType> getRenderTypes(@NotNull ItemStack itemStack, boolean fabulous) {
            if (THROW_ITEM_RENDER_TYPES) {
                throw new IllegalStateException("t26_errors_item_rt_boom");
            }
            return List.of(RenderType.solid());
        }

        @Override public boolean useAmbientOcclusion() { return true; }
        @Override public boolean isGui3d() { return true; }
        @Override public boolean usesBlockLight() { return true; }
        @Override public boolean isCustomRenderer() { return false; }
        @Override public @NotNull TextureAtlasSprite getParticleIcon() { return delegate.getParticleIcon(); }
        @Override public @NotNull ItemOverrides getOverrides() { return ItemOverrides.EMPTY; }
        @Override public @NotNull ItemTransforms getTransforms() { return delegate.getTransforms(); }
    }

    private static final class NoopVertexConsumer implements VertexConsumer {
        @Override public VertexConsumer vertex(double x, double y, double z) { return this; }
        @Override public VertexConsumer color(int r, int g, int b, int a) { return this; }
        @Override public VertexConsumer uv(float u, float v) { return this; }
        @Override public VertexConsumer overlayCoords(int u, int v) { return this; }
        @Override public VertexConsumer uv2(int u, int v) { return this; }
        @Override public VertexConsumer normal(float x, float y, float z) { return this; }
        @Override public void endVertex() {}
        @Override public void defaultColor(int r, int g, int b, int a) {}
        @Override public void unsetDefaultColor() {}
    }

    private static final class NoopBufferSource implements MultiBufferSource {
        private final VertexConsumer vc = new NoopVertexConsumer();

        @Override
        public VertexConsumer getBuffer(RenderType rt) {
            return vc;
        }
    }
}
