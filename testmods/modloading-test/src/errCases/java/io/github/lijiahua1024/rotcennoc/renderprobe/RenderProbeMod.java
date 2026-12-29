package io.github.lijiahua1024.rotcennoc.renderprobe;

import com.google.gson.JsonDeserializationContext;
import com.google.gson.JsonObject;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.GenericDirtMessageScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.model.EntityModel;
import net.minecraft.client.model.geom.ModelLayerLocation;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.geom.builders.CubeDeformation;
import net.minecraft.client.model.geom.builders.CubeListBuilder;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.client.model.geom.builders.MeshDefinition;
import net.minecraft.client.model.geom.builders.PartDefinition;
import net.minecraft.client.renderer.BlockEntityWithoutLevelRenderer;
import net.minecraft.client.renderer.ItemBlockRenderTypes;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.BlockElementFace;
import net.minecraft.client.renderer.block.model.BlockFaceUV;
import net.minecraft.client.renderer.block.model.FaceBakery;
import net.minecraft.client.renderer.block.model.ItemOverrides;
import net.minecraft.client.renderer.block.model.ItemTransforms;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.MobRenderer;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.client.resources.model.BlockModelRotation;
import net.minecraft.client.resources.model.Material;
import net.minecraft.client.resources.model.ModelBaker;
import net.minecraft.client.resources.model.ModelResourceLocation;
import net.minecraft.client.resources.model.ModelState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.Connection;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.RandomSource;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.decoration.ItemFrame;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.ChunkRenderTypeSet;
import net.minecraftforge.client.event.EntityRenderersEvent;
import net.minecraftforge.client.event.ModelEvent;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.client.extensions.common.IClientItemExtensions;
import net.minecraftforge.client.model.IDynamicBakedModel;
import net.minecraftforge.client.model.data.ModelData;
import net.minecraftforge.client.model.data.ModelProperty;
import net.minecraftforge.client.model.geometry.IGeometryBakingContext;
import net.minecraftforge.client.model.geometry.IGeometryLoader;
import net.minecraftforge.client.model.geometry.IUnbakedGeometry;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.EntityAttributeCreationEvent;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLClientSetupEvent;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * Pure Forge 1.20.1 render probe mod for Task 14 (Sodium / Indium / Iris / Embeddium / Oculus).
 * Registers all 5 required Forge client rendering features:
 *  1. Custom geometry loader block (IGeometryLoader -> non-cube stepped orange/yellow prism)
 *  2. BlockEntity with ModelData (renders bright green check if ModelData received, bright red X if missing)
 *  3. Explicit render-layer blocks:
 *     - cutout_json_block (Forge JSON "render_type": "minecraft:cutout")
 *     - translucent_api_block (ItemBlockRenderTypes.setRenderLayer -> translucent)
 *     - multi_layer_block (IDynamicBakedModel.getRenderTypes -> solid core + translucent shell)
 *  4. Custom Forge items: standard textured item + IClientItemExtensions.getCustomRenderer() (BEWLR)
 *  5. Custom Forge entity (EntityType + EntityModel + MobRenderer)
 *
 * When -Dartynis.renderprobe.out=<dir> is set, automatically enters a deterministic flat world,
 * builds a well-lit showcase stage in front of the camera, records telemetry counters, captures
 * scene.png, and exits cleanly.
 */
@Mod(RenderProbeMod.MOD_ID)
public final class RenderProbeMod {
    public static final String MOD_ID = "artynis_render_probe";
    private static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    private static final String OUT_DIR_PROP = System.getProperty("artynis.renderprobe.out", "");
    private static final String WORLD_NAME = System.getProperty("artynis.renderprobe.worldName", "t14_render_probe_world");
    private static final int WAIT_TICKS = Integer.getInteger("artynis.renderprobe.waitTicks", 70);

    public static final ModelProperty<Integer> PROBE_STATE_PROP = new ModelProperty<>();

    // ---- Registries ----
    public static final DeferredRegister<Block> BLOCKS = DeferredRegister.create(ForgeRegistries.BLOCKS, MOD_ID);
    public static final DeferredRegister<Item> ITEMS = DeferredRegister.create(ForgeRegistries.ITEMS, MOD_ID);
    public static final DeferredRegister<BlockEntityType<?>> BLOCK_ENTITIES =
            DeferredRegister.create(ForgeRegistries.BLOCK_ENTITY_TYPES, MOD_ID);
    public static final DeferredRegister<EntityType<?>> ENTITIES =
            DeferredRegister.create(ForgeRegistries.ENTITY_TYPES, MOD_ID);

    public static final RegistryObject<Block> CUSTOM_MODEL_BLOCK = BLOCKS.register("custom_model_block",
            () -> new Block(BlockBehaviour.Properties.copy(Blocks.STONE).noOcclusion()));
    public static final RegistryObject<Block> MODEL_DATA_BLOCK = BLOCKS.register("model_data_block",
            () -> new ModelDataBlock(BlockBehaviour.Properties.copy(Blocks.STONE)));
    public static final RegistryObject<Block> CUTOUT_JSON_BLOCK = BLOCKS.register("cutout_json_block",
            () -> new Block(BlockBehaviour.Properties.copy(Blocks.GLASS).noOcclusion()));
    public static final RegistryObject<Block> TRANSLUCENT_API_BLOCK = BLOCKS.register("translucent_api_block",
            () -> new Block(BlockBehaviour.Properties.copy(Blocks.GLASS).noOcclusion()));
    public static final RegistryObject<Block> MULTI_LAYER_BLOCK = BLOCKS.register("multi_layer_block",
            () -> new Block(BlockBehaviour.Properties.copy(Blocks.GLASS).noOcclusion()));

    public static final RegistryObject<Item> CUSTOM_MODEL_ITEM = ITEMS.register("custom_model_block",
            () -> new BlockItem(CUSTOM_MODEL_BLOCK.get(), new Item.Properties()));
    public static final RegistryObject<Item> MODEL_DATA_ITEM = ITEMS.register("model_data_block",
            () -> new BlockItem(MODEL_DATA_BLOCK.get(), new Item.Properties()));
    public static final RegistryObject<Item> CUTOUT_JSON_ITEM = ITEMS.register("cutout_json_block",
            () -> new BlockItem(CUTOUT_JSON_BLOCK.get(), new Item.Properties()));
    public static final RegistryObject<Item> TRANSLUCENT_API_ITEM = ITEMS.register("translucent_api_block",
            () -> new BlockItem(TRANSLUCENT_API_BLOCK.get(), new Item.Properties()));
    public static final RegistryObject<Item> MULTI_LAYER_ITEM = ITEMS.register("multi_layer_block",
            () -> new BlockItem(MULTI_LAYER_BLOCK.get(), new Item.Properties()));

    public static final RegistryObject<Item> PROBE_ITEM = ITEMS.register("probe_item",
            () -> new Item(new Item.Properties()));
    public static final RegistryObject<Item> CUSTOM_RENDERER_ITEM = ITEMS.register("custom_renderer_item",
            () -> new CustomRendererItem(new Item.Properties()));

    public static final RegistryObject<BlockEntityType<ModelDataBlockEntity>> MODEL_DATA_BE =
            BLOCK_ENTITIES.register("model_data_be",
                    () -> BlockEntityType.Builder.of(ModelDataBlockEntity::new, MODEL_DATA_BLOCK.get()).build(null));

    public static final RegistryObject<EntityType<ProbeEntity>> PROBE_ENTITY =
            ENTITIES.register("probe_entity",
                    () -> EntityType.Builder.<ProbeEntity>of(ProbeEntity::new, MobCategory.MISC)
                            .sized(0.8F, 1.8F)
                            .clientTrackingRange(8)
                            .build(new ResourceLocation(MOD_ID, "probe_entity").toString()));

    // ---- Telemetry counters ----
    private static final AtomicInteger customLoaderBakeCalls = new AtomicInteger(0);
    private static final AtomicInteger modifyBakingResultCalls = new AtomicInteger(0);
    private static final AtomicInteger beGetModelDataCalls = new AtomicInteger(0);
    private static final AtomicInteger modelGetModelDataCalls = new AtomicInteger(0);
    private static final AtomicInteger modelDataGetQuads5ArgCalls = new AtomicInteger(0);
    private static final AtomicInteger modelDataGetQuads3ArgCalls = new AtomicInteger(0);
    private static final AtomicInteger modelDataHits = new AtomicInteger(0);
    private static final AtomicInteger modelDataMisses = new AtomicInteger(0);
    private static final AtomicInteger multiLayerGetRenderTypesCalls = new AtomicInteger(0);
    private static final AtomicInteger multiLayerSolidQuadsCalls = new AtomicInteger(0);
    private static final AtomicInteger multiLayerTranslucentQuadsCalls = new AtomicInteger(0);
    private static final AtomicInteger multiLayerNullLayerQuadsCalls = new AtomicInteger(0);
    private static final AtomicInteger multiLayerUseAoCalls = new AtomicInteger(0);
    private static final AtomicInteger bewlrRenderCalls = new AtomicInteger(0);
    private static final AtomicInteger probeEntityRenderCalls = new AtomicInteger(0);
    private static final Map<String, AtomicInteger> renderStageCounts = new ConcurrentHashMap<>();

    // ---- Driver state ----
    private static volatile boolean sceneBuilt = false;
    private static volatile boolean clientTitleReached = false;
    private static volatile boolean clientLaunchRequested = false;
    private static volatile boolean clientEnteredWorld = false;
    private static volatile int clientTicksInWorld = 0;
    private static volatile int renderFramesAfterReady = 0;
    private static volatile boolean screenshotTaken = false;
    private static volatile boolean stopRequested = false;
    private static volatile String lastScreen = "<none>";
    private static volatile String failureReason = "";
    private static volatile String sceneImageSummary = "";
    private static final AtomicBoolean REPORT_WRITTEN = new AtomicBoolean(false);

    public RenderProbeMod() {
        IEventBus modBus = FMLJavaModLoadingContext.get().getModEventBus();
        BLOCKS.register(modBus);
        ITEMS.register(modBus);
        BLOCK_ENTITIES.register(modBus);
        ENTITIES.register(modBus);
        modBus.addListener(this::onEntityAttributes);

        MinecraftForge.EVENT_BUS.addListener(this::onServerTick);
        DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> ClientOnly.init(modBus));

        if (!OUT_DIR_PROP.isBlank()) {
            Runtime.getRuntime().addShutdownHook(new Thread(RenderProbeMod::writeTelemetryOnce, "RenderProbe-Report"));
            LOGGER.info("[RENDERPROBE] Driver active (out={}, world={}, waitTicks={})", OUT_DIR_PROP, WORLD_NAME, WAIT_TICKS);
        }
    }

    private void onEntityAttributes(EntityAttributeCreationEvent event) {
        event.put(PROBE_ENTITY.get(), Mob.createMobAttributes()
                .add(Attributes.MAX_HEALTH, 20.0D)
                .add(Attributes.MOVEMENT_SPEED, 0.2D)
                .build());
    }

    // ---- Showcase stage setup on integrated server ----
    private static final int STAGE_Y = 61;

    private void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || OUT_DIR_PROP.isBlank()) {
            return;
        }
        MinecraftServer server = event.getServer();
        ServerLevel level = server.overworld();
        if (level == null) return;

        if (!sceneBuilt) {
            List<ServerPlayer> players = server.getPlayerList().getPlayers();
            if (players.isEmpty()) {
                return;
            }
            try {
                buildShowcaseStage(server, level, players.get(0));
                sceneBuilt = true;
                LOGGER.info("[RENDERPROBE] Showcase stage built at y={}", STAGE_Y);
            } catch (Throwable t) {
                fail("buildShowcaseStage: " + t.getClass().getName() + ": " + t.getMessage());
                LOGGER.error("[RENDERPROBE] Failed building stage", t);
            }
        } else {
            // Keep player & time deterministic every tick
            level.setDayTime(6000L);
            for (ServerPlayer sp : server.getPlayerList().getPlayers()) {
                lockPlayerCamera(sp);
            }
        }
    }

    private static void buildShowcaseStage(MinecraftServer server, ServerLevel level, ServerPlayer player) {
        server.getGameRules().getRule(GameRules.RULE_DAYLIGHT).set(false, server);
        server.getGameRules().getRule(GameRules.RULE_WEATHER_CYCLE).set(false, server);
        server.getGameRules().getRule(GameRules.RULE_DOMOBSPAWNING).set(false, server);
        level.setDayTime(6000L);
        level.setWeatherParameters(60000, 0, false, false);

        // Clear air box above platform
        for (int x = -8; x <= 8; x++) {
            for (int y = STAGE_Y; y <= STAGE_Y + 8; y++) {
                for (int z = -3; z <= 11; z++) {
                    level.setBlock(new BlockPos(x, y, z), Blocks.AIR.defaultBlockState(), 3);
                }
            }
        }
        // Platform floor at y = STAGE_Y - 1 (60)
        for (int x = -8; x <= 8; x++) {
            for (int z = -3; z <= 11; z++) {
                level.setBlock(new BlockPos(x, STAGE_Y - 1, z), Blocks.SMOOTH_QUARTZ.defaultBlockState(), 3);
            }
        }
        // Small water strip in foreground (y = 60, z = 3) for shader/water visibility
        for (int x = -3; x <= 3; x++) {
            level.setBlock(new BlockPos(x, STAGE_Y - 2, 3), Blocks.STONE.defaultBlockState(), 3);
            level.setBlock(new BlockPos(x, STAGE_Y - 1, 3), Blocks.WATER.defaultBlockState(), 3);
        }
        // High-contrast checkerboard wall behind blocks at z = -2 (makes cutout & translucent unmistakable)
        for (int x = -7; x <= 7; x++) {
            for (int y = STAGE_Y; y <= STAGE_Y + 5; y++) {
                Block wool = ((x + y) & 1) == 0 ? Blocks.WHITE_WOOL : Blocks.BLACK_WOOL;
                level.setBlock(new BlockPos(x, y, -2), wool.defaultBlockState(), 3);
            }
        }
        // Pedestal row at y = STAGE_Y (61), z = 0
        for (int x = -6; x <= 6; x++) {
            level.setBlock(new BlockPos(x, STAGE_Y, 0), Blocks.POLISHED_ANDESITE.defaultBlockState(), 3);
        }

        int by = STAGE_Y + 1; // y = 62
        // 1. Custom IGeometryLoader block (x = -5)
        level.setBlock(new BlockPos(-5, by, 0), CUSTOM_MODEL_BLOCK.get().defaultBlockState(), 3);

        // 2. ModelData BlockEntity block (x = -3)
        BlockPos mdPos = new BlockPos(-3, by, 0);
        level.setBlock(mdPos, MODEL_DATA_BLOCK.get().defaultBlockState(), 3);
        BlockEntity be = level.getBlockEntity(mdPos);
        if (be instanceof ModelDataBlockEntity mbe) {
            mbe.setActiveFlag(1);
        }

        // 3a. Cutout JSON render_type block (x = -1)
        level.setBlock(new BlockPos(-1, by, 0), CUTOUT_JSON_BLOCK.get().defaultBlockState(), 3);

        // 3b. Translucent setRenderLayer block (x = 0)
        level.setBlock(new BlockPos(0, by, 0), TRANSLUCENT_API_BLOCK.get().defaultBlockState(), 3);

        // 3c. Multi-layer ChunkRenderTypeSet block (x = 1)
        level.setBlock(new BlockPos(1, by, 0), MULTI_LAYER_BLOCK.get().defaultBlockState(), 3);

        // 4a. Forge item on ItemFrame (x = 3)
        level.setBlock(new BlockPos(3, by, 0), Blocks.WHITE_CONCRETE.defaultBlockState(), 3);
        ItemFrame frameStd = new ItemFrame(level, new BlockPos(3, by, 1), Direction.SOUTH);
        frameStd.setItem(new ItemStack(PROBE_ITEM.get()), false);
        frameStd.setRotation(0);
        frameStd.setInvulnerable(true);
        level.addFreshEntity(frameStd);

        // 4b. Forge BEWLR custom renderer item on ItemFrame (x = 4)
        level.setBlock(new BlockPos(4, by, 0), Blocks.WHITE_CONCRETE.defaultBlockState(), 3);
        ItemFrame frameBewlr = new ItemFrame(level, new BlockPos(4, by, 1), Direction.SOUTH);
        frameBewlr.setItem(new ItemStack(CUSTOM_RENDERER_ITEM.get()), false);
        frameBewlr.setRotation(0);
        frameBewlr.setInvulnerable(true);
        level.addFreshEntity(frameBewlr);

        // 5. Custom Forge Entity (x = 5.5, y = 62.0, z = 0.2, facing south toward camera)
        ProbeEntity entity = PROBE_ENTITY.get().create(level);
        if (entity != null) {
            entity.moveTo(5.5D, by, 0.2D, 0.0F, 0.0F);
            entity.setNoAi(true);
            entity.setNoGravity(true);
            entity.setInvulnerable(true);
            entity.yBodyRot = 0.0F;
            entity.yBodyRotO = 0.0F;
            entity.yHeadRot = 0.0F;
            entity.yHeadRotO = 0.0F;
            level.addFreshEntity(entity);
        }

        // Put player in creative mode looking squarely at showcase stage
        player.setGameMode(GameType.CREATIVE);
        lockPlayerCamera(player);
    }

    private static void lockPlayerCamera(ServerPlayer sp) {
        sp.getAbilities().mayfly = true;
        sp.getAbilities().flying = true;
        sp.onUpdateAbilities();
        sp.setDeltaMovement(0, 0, 0);
        sp.teleportTo(0.4D, STAGE_Y + 0.8D, 7.6D);
        sp.setYRot(180.0F);
        sp.setXRot(6.0F);
        sp.setYHeadRot(180.0F);
    }

    // ---- Blocks / BlockEntity / Item / Entity ----

    public static final class ModelDataBlock extends Block implements EntityBlock {
        public ModelDataBlock(Properties props) {
            super(props);
        }

        @Nullable
        @Override
        public BlockEntity newBlockEntity(@NotNull BlockPos pos, @NotNull BlockState state) {
            return new ModelDataBlockEntity(pos, state);
        }
    }

    public static final class ModelDataBlockEntity extends BlockEntity {
        private int activeFlag = 1;

        public ModelDataBlockEntity(BlockPos pos, BlockState state) {
            super(MODEL_DATA_BE.get(), pos, state);
        }

        public void setActiveFlag(int flag) {
            this.activeFlag = flag;
            setChanged();
            if (level != null && !level.isClientSide) {
                level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), 3);
            }
        }

        @Override
        public void onLoad() {
            super.onLoad();
            if (level != null && level.isClientSide) {
                requestModelDataUpdate();
                level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), 3);
            }
        }

        @Override
        protected void saveAdditional(@NotNull CompoundTag tag) {
            super.saveAdditional(tag);
            tag.putInt("ActiveFlag", activeFlag);
        }

        @Override
        public void load(@NotNull CompoundTag tag) {
            super.load(tag);
            this.activeFlag = tag.contains("ActiveFlag") ? tag.getInt("ActiveFlag") : 1;
        }

        @Override
        public @NotNull CompoundTag getUpdateTag() {
            CompoundTag tag = super.getUpdateTag();
            tag.putInt("ActiveFlag", activeFlag);
            return tag;
        }

        @Override
        public void handleUpdateTag(CompoundTag tag) {
            super.handleUpdateTag(tag);
            this.activeFlag = tag.contains("ActiveFlag") ? tag.getInt("ActiveFlag") : 1;
            if (level != null && level.isClientSide) {
                requestModelDataUpdate();
                level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), 3);
            }
        }

        @Nullable
        @Override
        public Packet<ClientGamePacketListener> getUpdatePacket() {
            return ClientboundBlockEntityDataPacket.create(this);
        }

        @Override
        public void onDataPacket(Connection net, ClientboundBlockEntityDataPacket pkt) {
            CompoundTag tag = pkt.getTag();
            if (tag != null) {
                handleUpdateTag(tag);
            }
        }

        @Override
        public @NotNull ModelData getModelData() {
            beGetModelDataCalls.incrementAndGet();
            return ModelData.builder().with(PROBE_STATE_PROP, activeFlag).build();
        }
    }

    public static final class CustomRendererItem extends Item {
        public CustomRendererItem(Properties props) {
            super(props);
        }

        @Override
        public void initializeClient(@NotNull Consumer<IClientItemExtensions> consumer) {
            consumer.accept(new IClientItemExtensions() {
                private BlockEntityWithoutLevelRenderer renderer;

                @Override
                public BlockEntityWithoutLevelRenderer getCustomRenderer() {
                    if (renderer == null) {
                        renderer = new ProbeItemBEWLR();
                    }
                    return renderer;
                }
            });
        }
    }

    public static final class ProbeEntity extends PathfinderMob {
        public ProbeEntity(EntityType<? extends PathfinderMob> type, Level level) {
            super(type, level);
        }
    }

    // ---- Client-only code ----

    private static final class ClientOnly {
        private static final ResourceLocation TEX_PRISM_BASE = new ResourceLocation(MOD_ID, "block/prism_base");
        private static final ResourceLocation TEX_PRISM_TOP = new ResourceLocation(MOD_ID, "block/prism_top");
        private static final ResourceLocation TEX_MD_OK = new ResourceLocation(MOD_ID, "block/model_data_ok");
        private static final ResourceLocation TEX_MD_MISSING = new ResourceLocation(MOD_ID, "block/model_data_missing");
        private static final ResourceLocation TEX_MULTI_CORE = new ResourceLocation(MOD_ID, "block/multi_core");
        private static final ResourceLocation TEX_MULTI_SHELL = new ResourceLocation(MOD_ID, "block/multi_shell");
        private static final ResourceLocation TEX_ENTITY = new ResourceLocation(MOD_ID, "textures/entity/probe_entity.png");

        static void init(IEventBus modBus) {
            modBus.addListener(ClientOnly::onClientSetup);
            modBus.addListener(ClientOnly::onRegisterGeometryLoaders);
            modBus.addListener(ClientOnly::onModifyBakingResult);
            modBus.addListener(ClientOnly::onRegisterLayerDefs);
            modBus.addListener(ClientOnly::onRegisterEntityRenderers);

            MinecraftForge.EVENT_BUS.addListener(ClientOnly::onRenderLevelStage);
            if (!OUT_DIR_PROP.isBlank()) {
                MinecraftForge.EVENT_BUS.addListener(ClientOnly::onClientTick);
                MinecraftForge.EVENT_BUS.addListener(ClientOnly::onRenderTick);
            }
        }

        @SuppressWarnings("deprecation")
        private static void onClientSetup(FMLClientSetupEvent event) {
            event.enqueueWork(() -> {
                // Explicitly use Forge ItemBlockRenderTypes.setRenderLayer for translucent_api_block
                ItemBlockRenderTypes.setRenderLayer(TRANSLUCENT_API_BLOCK.get(), RenderType.translucent());
            });
        }

        private static void onRegisterGeometryLoaders(ModelEvent.RegisterGeometryLoaders event) {
            event.register("custom_prism", new CustomPrismLoader());
        }

        private static void onModifyBakingResult(ModelEvent.ModifyBakingResult event) {
            modifyBakingResultCalls.incrementAndGet();
            Map<ResourceLocation, BakedModel> models = event.getModels();
            ModelResourceLocation mdLoc = new ModelResourceLocation(new ResourceLocation(MOD_ID, "model_data_block"), "");
            BakedModel origMd = models.get(mdLoc);
            if (origMd != null) {
                models.put(mdLoc, new ModelDataDynamicModel(origMd));
            }
            ModelResourceLocation mlLoc = new ModelResourceLocation(new ResourceLocation(MOD_ID, "multi_layer_block"), "");
            BakedModel origMl = models.get(mlLoc);
            if (origMl != null) {
                models.put(mlLoc, new MultiLayerDynamicModel(origMl));
            }
        }

        private static void onRegisterLayerDefs(EntityRenderersEvent.RegisterLayerDefinitions event) {
            event.registerLayerDefinition(ProbeEntityModel.LAYER_LOCATION, ProbeEntityModel::createBodyLayer);
        }

        private static void onRegisterEntityRenderers(EntityRenderersEvent.RegisterRenderers event) {
            event.registerEntityRenderer(PROBE_ENTITY.get(), ProbeEntityRenderer::new);
        }

        private static void onRenderLevelStage(RenderLevelStageEvent event) {
            renderStageCounts
                    .computeIfAbsent(event.getStage().toString(), k -> new AtomicInteger())
                    .incrementAndGet();
        }

        private static void onClientTick(TickEvent.ClientTickEvent event) {
            if (event.phase != TickEvent.Phase.END) return;
            try {
                Minecraft mc = Minecraft.getInstance();
                Screen screen = mc.screen;
                String screenName = screen == null ? "<null>" : screen.getClass().getName();
                if (!screenName.equals(lastScreen)) {
                    lastScreen = screenName;
                    LOGGER.info("[RENDERPROBE] CLIENT_SCREEN -> {}", screenName);
                }
                if (!clientLaunchRequested) {
                    if (mc.getOverlay() == null && screen instanceof TitleScreen) {
                        clientTitleReached = true;
                        clientLaunchRequested = true;
                        mc.execute(() -> launchFlatWorld(mc));
                    }
                    return;
                }
                if (stopRequested) return;
                if (mc.level != null && mc.player != null) {
                    if (!clientEnteredWorld) {
                        clientEnteredWorld = true;
                        mc.options.hideGui = true;
                        LOGGER.info("[RENDERPROBE] CLIENT_ENTERED_WORLD");
                    }
                    mc.options.hideGui = true;
                    if (sceneBuilt) {
                        mc.player.setPos(0.4D, STAGE_Y + 0.8D, 7.6D);
                        mc.player.setYRot(180.0F);
                        mc.player.setXRot(6.0F);
                        mc.player.yRotO = 180.0F;
                        mc.player.xRotO = 6.0F;
                        clientTicksInWorld++;
                        // Periodically remind ModelDataBlockEntity to ensure chunk rebuild picked up ModelData
                        if (clientTicksInWorld == 10 || clientTicksInWorld == 25) {
                            BlockPos mdPos = new BlockPos(-3, STAGE_Y + 1, 0);
                            BlockEntity be = mc.level.getBlockEntity(mdPos);
                            if (be != null) {
                                be.requestModelDataUpdate();
                                mc.level.sendBlockUpdated(mdPos, be.getBlockState(), be.getBlockState(), 3);
                            }
                            mc.levelRenderer.setBlocksDirty(-6, STAGE_Y, -3, 6, STAGE_Y + 5, 3);
                        }
                    }
                }
            } catch (Throwable t) {
                fail("onClientTick: " + t.getClass().getName() + ": " + t.getMessage());
                LOGGER.error("[RENDERPROBE] onClientTick error", t);
            }
        }

        private static void onRenderTick(TickEvent.RenderTickEvent event) {
            if (event.phase != TickEvent.Phase.END || stopRequested || !clientEnteredWorld || !sceneBuilt) {
                return;
            }
            if (clientTicksInWorld < WAIT_TICKS) {
                return;
            }
            renderFramesAfterReady++;
            if (renderFramesAfterReady < 8 || screenshotTaken) {
                return;
            }
            screenshotTaken = true;
            try {
                Minecraft mc = Minecraft.getInstance();
                Path outDir = Path.of(OUT_DIR_PROP);
                Files.createDirectories(outDir);
                Path png = outDir.resolve("scene.png");
                try (NativeImage img = Screenshot.takeScreenshot(mc.getMainRenderTarget())) {
                    img.writeToFile(png);
                    sceneImageSummary = summarizeImage(img);
                }
                LOGGER.info("[RENDERPROBE] Captured screenshot {} ({})", png, sceneImageSummary);
            } catch (Throwable t) {
                fail("captureScreenshot: " + t.getClass().getName() + ": " + t.getMessage());
                LOGGER.error("[RENDERPROBE] Screenshot failed", t);
            } finally {
                stopRequested = true;
                Minecraft mc = Minecraft.getInstance();
                mc.execute(() -> disconnectAndStop(mc));
            }
        }

        private static void launchFlatWorld(Minecraft mc) {
            try {
                LevelSettings settings = new LevelSettings(
                        WORLD_NAME, GameType.CREATIVE, false, Difficulty.PEACEFUL,
                        true, new GameRules(), WorldDataConfiguration.DEFAULT);
                WorldOptions options = new WorldOptions(20261229L, false, false);
                mc.createWorldOpenFlows().createFreshLevel(
                        WORLD_NAME, settings, options,
                        regAccess -> regAccess.registryOrThrow(Registries.WORLD_PRESET)
                                .getHolderOrThrow(WorldPresets.FLAT)
                                .value()
                                .createWorldDimensions());
            } catch (Throwable t) {
                fail("launchFlatWorld: " + t.getClass().getName() + ": " + t.getMessage());
                writeTelemetryOnce();
                mc.stop();
            }
        }

        private static void disconnectAndStop(Minecraft mc) {
            try {
                if (mc.level != null) {
                    mc.level.disconnect();
                }
                mc.clearLevel(new GenericDirtMessageScreen(Component.literal("Saving render probe world")));
                mc.setScreen(new TitleScreen());
            } catch (Throwable t) {
                LOGGER.warn("[RENDERPROBE] disconnect error", t);
            } finally {
                writeTelemetryOnce();
                mc.stop();
            }
        }

        // ---- Quad builder helper using vanilla FaceBakery (calls Forge 6-arg BakedQuad ctor) ----
        static List<BakedQuad> bakeBoxQuads(float x1, float y1, float z1, float x2, float y2, float z2,
                                            TextureAtlasSprite sprite, ResourceLocation loc) {
            FaceBakery bakery = new FaceBakery();
            Vector3f from = new Vector3f(x1, y1, z1);
            Vector3f to = new Vector3f(x2, y2, z2);
            List<BakedQuad> quads = new ArrayList<>(6);
            for (Direction dir : Direction.values()) {
                BlockFaceUV uv = new BlockFaceUV(new float[]{0.0F, 0.0F, 16.0F, 16.0F}, 0);
                BlockElementFace face = new BlockElementFace(null, -1, "", uv);
                quads.add(bakery.bakeQuad(from, to, face, sprite, dir, BlockModelRotation.X0_Y0, null, true, loc));
            }
            return quads;
        }

        // 1. Custom IGeometryLoader (two-tier stepped prism: bottom 16x8x16 orange + top 8x8x8 yellow)
        private static final class CustomPrismLoader implements IGeometryLoader<CustomPrismGeometry> {
            @Override
            public CustomPrismGeometry read(JsonObject jsonObject, JsonDeserializationContext ctx) {
                return new CustomPrismGeometry();
            }
        }

        private static final class CustomPrismGeometry implements IUnbakedGeometry<CustomPrismGeometry> {
            @Override
            public BakedModel bake(IGeometryBakingContext context, ModelBaker baker,
                                   Function<Material, TextureAtlasSprite> spriteGetter,
                                   ModelState modelState, ItemOverrides overrides, ResourceLocation modelLocation) {
                customLoaderBakeCalls.incrementAndGet();
                TextureAtlasSprite baseSprite = spriteGetter.apply(new Material(TextureAtlas.LOCATION_BLOCKS, TEX_PRISM_BASE));
                TextureAtlasSprite topSprite = spriteGetter.apply(new Material(TextureAtlas.LOCATION_BLOCKS, TEX_PRISM_TOP));
                List<BakedQuad> allQuads = new ArrayList<>(12);
                allQuads.addAll(bakeBoxQuads(0F, 0F, 0F, 16F, 8F, 16F, baseSprite, modelLocation));
                allQuads.addAll(bakeBoxQuads(4F, 8F, 4F, 12F, 16F, 12F, topSprite, modelLocation));
                return new SimpleQuadsModel(allQuads, baseSprite, ChunkRenderTypeSet.of(RenderType.solid()));
            }
        }

        private static final class SimpleQuadsModel implements IDynamicBakedModel {
            private final List<BakedQuad> quads;
            private final TextureAtlasSprite particle;
            private final ChunkRenderTypeSet renderTypes;

            SimpleQuadsModel(List<BakedQuad> quads, TextureAtlasSprite particle, ChunkRenderTypeSet renderTypes) {
                this.quads = quads;
                this.particle = particle;
                this.renderTypes = renderTypes;
            }

            @Override
            public @NotNull List<BakedQuad> getQuads(@Nullable BlockState state, @Nullable Direction side,
                                                     @NotNull RandomSource rand, @NotNull ModelData extraData,
                                                     @Nullable RenderType renderType) {
                if (side != null) return List.of();
                if (renderType != null && !renderTypes.contains(renderType)) return List.of();
                return quads;
            }

            @Override
            public @NotNull ChunkRenderTypeSet getRenderTypes(@NotNull BlockState state, @NotNull RandomSource rand,
                                                              @NotNull ModelData data) {
                return renderTypes;
            }

            @Override public boolean useAmbientOcclusion() { return true; }
            @Override public boolean isGui3d() { return true; }
            @Override public boolean usesBlockLight() { return true; }
            @Override public boolean isCustomRenderer() { return false; }
            @Override public @NotNull TextureAtlasSprite getParticleIcon() { return particle; }
            @Override public @NotNull ItemOverrides getOverrides() { return ItemOverrides.EMPTY; }
            @Override public @NotNull ItemTransforms getTransforms() { return ItemTransforms.NO_TRANSFORMS; }
        }

        // 2. ModelData dynamic baked model: GREEN if ModelData has PROBE_STATE_PROP == 1, RED otherwise
        private static final class ModelDataDynamicModel implements IDynamicBakedModel {
            private final BakedModel fallback;
            private volatile List<BakedQuad> okQuads;
            private volatile List<BakedQuad> missingQuads;

            ModelDataDynamicModel(BakedModel fallback) {
                this.fallback = fallback;
            }

            private void ensureQuads() {
                if (okQuads != null) return;
                Function<ResourceLocation, TextureAtlasSprite> atlas =
                        Minecraft.getInstance().getTextureAtlas(TextureAtlas.LOCATION_BLOCKS);
                TextureAtlasSprite sOk = atlas.apply(TEX_MD_OK);
                TextureAtlasSprite sMiss = atlas.apply(TEX_MD_MISSING);
                okQuads = bakeBoxQuads(0F, 0F, 0F, 16F, 16F, 16F, sOk, new ResourceLocation(MOD_ID, "md_ok"));
                missingQuads = bakeBoxQuads(0F, 0F, 0F, 16F, 16F, 16F, sMiss, new ResourceLocation(MOD_ID, "md_miss"));
            }

            @Override
            public @NotNull ModelData getModelData(@NotNull BlockAndTintGetter level, @NotNull BlockPos pos,
                                                   @NotNull BlockState state, @NotNull ModelData modelData) {
                modelGetModelDataCalls.incrementAndGet();
                return modelData;
            }

            @Override
            public @NotNull List<BakedQuad> getQuads(@Nullable BlockState state, @Nullable Direction side,
                                                     @NotNull RandomSource rand) {
                modelDataGetQuads3ArgCalls.incrementAndGet();
                return getQuads(state, side, rand, ModelData.EMPTY, null);
            }

            @Override
            public @NotNull List<BakedQuad> getQuads(@Nullable BlockState state, @Nullable Direction side,
                                                     @NotNull RandomSource rand, @NotNull ModelData extraData,
                                                     @Nullable RenderType renderType) {
                modelDataGetQuads5ArgCalls.incrementAndGet();
                if (side != null) return List.of();
                ensureQuads();
                Integer v = extraData.get(PROBE_STATE_PROP);
                if (v != null && v == 1) {
                    modelDataHits.incrementAndGet();
                    return okQuads;
                }
                modelDataMisses.incrementAndGet();
                return missingQuads;
            }

            @Override
            public @NotNull ChunkRenderTypeSet getRenderTypes(@NotNull BlockState state, @NotNull RandomSource rand,
                                                              @NotNull ModelData data) {
                return ChunkRenderTypeSet.of(RenderType.solid());
            }

            @Override public boolean useAmbientOcclusion() { return true; }
            @Override public boolean isGui3d() { return true; }
            @Override public boolean usesBlockLight() { return true; }
            @Override public boolean isCustomRenderer() { return false; }
            @Override public @NotNull TextureAtlasSprite getParticleIcon() { return fallback.getParticleIcon(); }
            @Override public @NotNull ItemOverrides getOverrides() { return ItemOverrides.EMPTY; }
        }

        // 3c. Multi-layer dynamic baked model: solid magenta core (4..12) + translucent yellow outer shell (0..16)
        private static final class MultiLayerDynamicModel implements IDynamicBakedModel {
            private static final ChunkRenderTypeSet LAYERS =
                    ChunkRenderTypeSet.of(RenderType.solid(), RenderType.translucent());
            private final BakedModel fallback;
            private volatile List<BakedQuad> coreQuads;
            private volatile List<BakedQuad> shellQuads;

            MultiLayerDynamicModel(BakedModel fallback) {
                this.fallback = fallback;
            }

            private void ensureQuads() {
                if (coreQuads != null) return;
                Function<ResourceLocation, TextureAtlasSprite> atlas =
                        Minecraft.getInstance().getTextureAtlas(TextureAtlas.LOCATION_BLOCKS);
                coreQuads = bakeBoxQuads(4F, 4F, 4F, 12F, 12F, 12F,
                        atlas.apply(TEX_MULTI_CORE), new ResourceLocation(MOD_ID, "ml_core"));
                shellQuads = bakeBoxQuads(0F, 0F, 0F, 16F, 16F, 16F,
                        atlas.apply(TEX_MULTI_SHELL), new ResourceLocation(MOD_ID, "ml_shell"));
            }

            @Override
            public @NotNull ChunkRenderTypeSet getRenderTypes(@NotNull BlockState state, @NotNull RandomSource rand,
                                                              @NotNull ModelData data) {
                multiLayerGetRenderTypesCalls.incrementAndGet();
                return LAYERS;
            }

            @Override
            public boolean useAmbientOcclusion(BlockState state, RenderType renderType) {
                multiLayerUseAoCalls.incrementAndGet();
                return true;
            }

            @Override
            public @NotNull List<BakedQuad> getQuads(@Nullable BlockState state, @Nullable Direction side,
                                                     @NotNull RandomSource rand, @NotNull ModelData extraData,
                                                     @Nullable RenderType renderType) {
                if (side != null) return List.of();
                ensureQuads();
                if (renderType == null) {
                    multiLayerNullLayerQuadsCalls.incrementAndGet();
                    return coreQuads;
                }
                if (renderType == RenderType.solid()) {
                    multiLayerSolidQuadsCalls.incrementAndGet();
                    return coreQuads;
                }
                if (renderType == RenderType.translucent()) {
                    multiLayerTranslucentQuadsCalls.incrementAndGet();
                    return shellQuads;
                }
                return List.of();
            }

            @Override public boolean useAmbientOcclusion() { return true; }
            @Override public boolean isGui3d() { return true; }
            @Override public boolean usesBlockLight() { return true; }
            @Override public boolean isCustomRenderer() { return false; }
            @Override public @NotNull TextureAtlasSprite getParticleIcon() { return fallback.getParticleIcon(); }
            @Override public @NotNull ItemOverrides getOverrides() { return ItemOverrides.EMPTY; }
        }

        // 5. Custom Entity Model + Renderer
        private static final class ProbeEntityModel extends EntityModel<ProbeEntity> {
            static final ModelLayerLocation LAYER_LOCATION =
                    new ModelLayerLocation(new ResourceLocation(MOD_ID, "probe_entity"), "main");
            private final ModelPart root;

            ProbeEntityModel(ModelPart root) {
                this.root = root;
            }

            static LayerDefinition createBodyLayer() {
                MeshDefinition mesh = new MeshDefinition();
                PartDefinition part = mesh.getRoot();
                part.addOrReplaceChild("head",
                        CubeListBuilder.create().texOffs(0, 0).addBox(-4.0F, -8.0F, -4.0F, 8.0F, 8.0F, 8.0F, CubeDeformation.NONE),
                        PartPose.offset(0.0F, 4.0F, 0.0F));
                part.addOrReplaceChild("body",
                        CubeListBuilder.create().texOffs(0, 16).addBox(-5.0F, 4.0F, -3.0F, 10.0F, 12.0F, 6.0F, CubeDeformation.NONE),
                        PartPose.ZERO);
                part.addOrReplaceChild("left_leg",
                        CubeListBuilder.create().texOffs(32, 0).addBox(-4.0F, 16.0F, -2.0F, 3.0F, 8.0F, 4.0F, CubeDeformation.NONE),
                        PartPose.ZERO);
                part.addOrReplaceChild("right_leg",
                        CubeListBuilder.create().texOffs(32, 16).addBox(1.0F, 16.0F, -2.0F, 3.0F, 8.0F, 4.0F, CubeDeformation.NONE),
                        PartPose.ZERO);
                return LayerDefinition.create(mesh, 64, 32);
            }

            @Override
            public void setupAnim(@NotNull ProbeEntity entity, float limbSwing, float limbSwingAmount,
                                  float ageInTicks, float netHeadYaw, float headPitch) {
                // Static deterministic pose
            }

            @Override
            public void renderToBuffer(@NotNull PoseStack poseStack, @NotNull VertexConsumer consumer,
                                       int packedLight, int packedOverlay, float r, float g, float b, float a) {
                root.render(poseStack, consumer, packedLight, packedOverlay, r, g, b, a);
            }
        }

        private static final class ProbeEntityRenderer extends MobRenderer<ProbeEntity, ProbeEntityModel> {
            ProbeEntityRenderer(EntityRendererProvider.Context ctx) {
                super(ctx, new ProbeEntityModel(ctx.bakeLayer(ProbeEntityModel.LAYER_LOCATION)), 0.4F);
            }

            @Override
            public void render(@NotNull ProbeEntity entity, float entityYaw, float partialTicks,
                               @NotNull PoseStack poseStack, @NotNull MultiBufferSource buffer, int packedLight) {
                probeEntityRenderCalls.incrementAndGet();
                super.render(entity, entityYaw, partialTicks, poseStack, buffer, packedLight);
            }

            @Override
            public @NotNull ResourceLocation getTextureLocation(@NotNull ProbeEntity entity) {
                return TEX_ENTITY;
            }
        }
    }

    // 4b. Forge BEWLR custom item renderer (draws a bright cyan/magenta solid cube in-frame)
    private static final class ProbeItemBEWLR extends BlockEntityWithoutLevelRenderer {
        private static final ResourceLocation TEX = new ResourceLocation(MOD_ID, "textures/block/multi_core.png");

        ProbeItemBEWLR() {
            super(Minecraft.getInstance().getBlockEntityRenderDispatcher(), Minecraft.getInstance().getEntityModels());
        }

        @Override
        public void renderByItem(@NotNull ItemStack stack, @NotNull ItemDisplayContext ctx,
                                 @NotNull PoseStack poseStack, @NotNull MultiBufferSource buffer,
                                 int packedLight, int packedOverlay) {
            bewlrRenderCalls.incrementAndGet();
            VertexConsumer vc = buffer.getBuffer(RenderType.entitySolid(TEX));
            PoseStack.Pose pose = poseStack.last();
            Matrix4f mat = pose.pose();
            Matrix3f norm = pose.normal();
            float a = 0.15F, b = 0.85F;
            // Front (+Z) face: bright cyan-tinted quad
            emitQuad(vc, mat, norm, a, a, b, b, a, b, b, b, b, a, b, b, 0, 0, 1, 0, 240, 255, packedLight, packedOverlay);
            // Back (-Z) face
            emitQuad(vc, mat, norm, b, a, a, a, a, a, a, b, a, b, b, a, 0, 0, -1, 255, 60, 220, packedLight, packedOverlay);
            // Top (+Y) face
            emitQuad(vc, mat, norm, a, b, b, b, b, b, b, b, a, a, b, a, 0, 1, 0, 255, 220, 40, packedLight, packedOverlay);
            // Left (-X) and Right (+X)
            emitQuad(vc, mat, norm, a, a, a, a, a, b, a, b, b, a, b, a, -1, 0, 0, 200, 60, 255, packedLight, packedOverlay);
            emitQuad(vc, mat, norm, b, a, b, b, a, a, b, b, a, b, b, b, 1, 0, 0, 200, 60, 255, packedLight, packedOverlay);
        }

        private static void emitQuad(VertexConsumer vc, Matrix4f mat, Matrix3f norm,
                                     float x1, float y1, float z1,
                                     float x2, float y2, float z2,
                                     float x3, float y3, float z3,
                                     float x4, float y4, float z4,
                                     float nx, float ny, float nz,
                                     int r, int g, int b, int light, int overlay) {
            vc.vertex(mat, x1, y1, z1).color(r, g, b, 255).uv(0F, 1F).overlayCoords(overlay).uv2(light).normal(norm, nx, ny, nz).endVertex();
            vc.vertex(mat, x2, y2, z2).color(r, g, b, 255).uv(1F, 1F).overlayCoords(overlay).uv2(light).normal(norm, nx, ny, nz).endVertex();
            vc.vertex(mat, x3, y3, z3).color(r, g, b, 255).uv(1F, 0F).overlayCoords(overlay).uv2(light).normal(norm, nx, ny, nz).endVertex();
            vc.vertex(mat, x4, y4, z4).color(r, g, b, 255).uv(0F, 0F).overlayCoords(overlay).uv2(light).normal(norm, nx, ny, nz).endVertex();
        }
    }

    private static String summarizeImage(NativeImage img) {
        int w = img.getWidth();
        int h = img.getHeight();
        long rSum = 0, gSum = 0, bSum = 0;
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int abgr = img.getPixelRGBA(x, y);
                rSum += abgr & 0xFF;
                gSum += (abgr >>> 8) & 0xFF;
                bSum += (abgr >>> 16) & 0xFF;
            }
        }
        long n = (long) w * h;
        return String.format("%dx%d meanRGB=(%.1f,%.1f,%.1f)", w, h, (double) rSum / n, (double) gSum / n, (double) bSum / n);
    }

    private static void fail(String reason) {
        if (failureReason.isEmpty()) {
            failureReason = reason;
        }
    }

    private static void writeTelemetryOnce() {
        if (OUT_DIR_PROP.isBlank() || !REPORT_WRITTEN.compareAndSet(false, true)) {
            return;
        }
        try {
            List<String> loadedModIds = new ArrayList<>();
            try {
                ModList.get().getMods().forEach(info -> loadedModIds.add(info.getModId()));
                Collections.sort(loadedModIds);
            } catch (Throwable ignored) {}

            Map<String, Integer> stages = new LinkedHashMap<>();
            List<String> stageKeys = new ArrayList<>(renderStageCounts.keySet());
            Collections.sort(stageKeys);
            for (String k : stageKeys) {
                stages.put(k, renderStageCounts.get(k).get());
            }

            boolean passed = failureReason.isEmpty() && clientTitleReached && clientEnteredWorld && sceneBuilt && screenshotTaken;

            StringBuilder sb = new StringBuilder();
            sb.append("{\n");
            sb.append("  \"passed\": ").append(passed).append(",\n");
            sb.append("  \"client_title_reached\": ").append(clientTitleReached).append(",\n");
            sb.append("  \"client_entered_world\": ").append(clientEnteredWorld).append(",\n");
            sb.append("  \"scene_built\": ").append(sceneBuilt).append(",\n");
            sb.append("  \"screenshot_taken\": ").append(screenshotTaken).append(",\n");
            sb.append("  \"client_ticks_in_world\": ").append(clientTicksInWorld).append(",\n");
            sb.append("  \"last_screen\": ").append(jsonStr(lastScreen)).append(",\n");
            sb.append("  \"scene_image_summary\": ").append(jsonStr(sceneImageSummary)).append(",\n");
            sb.append("  \"failure_reason\": ").append(jsonStr(failureReason)).append(",\n");
            sb.append("  \"counters\": {\n");
            sb.append("    \"custom_loader_bake_calls\": ").append(customLoaderBakeCalls.get()).append(",\n");
            sb.append("    \"modify_baking_result_calls\": ").append(modifyBakingResultCalls.get()).append(",\n");
            sb.append("    \"be_get_model_data_calls\": ").append(beGetModelDataCalls.get()).append(",\n");
            sb.append("    \"model_get_model_data_calls\": ").append(modelGetModelDataCalls.get()).append(",\n");
            sb.append("    \"model_data_get_quads_5arg_calls\": ").append(modelDataGetQuads5ArgCalls.get()).append(",\n");
            sb.append("    \"model_data_get_quads_3arg_calls\": ").append(modelDataGetQuads3ArgCalls.get()).append(",\n");
            sb.append("    \"model_data_hits\": ").append(modelDataHits.get()).append(",\n");
            sb.append("    \"model_data_misses\": ").append(modelDataMisses.get()).append(",\n");
            sb.append("    \"multi_layer_get_render_types_calls\": ").append(multiLayerGetRenderTypesCalls.get()).append(",\n");
            sb.append("    \"multi_layer_solid_quads_calls\": ").append(multiLayerSolidQuadsCalls.get()).append(",\n");
            sb.append("    \"multi_layer_translucent_quads_calls\": ").append(multiLayerTranslucentQuadsCalls.get()).append(",\n");
            sb.append("    \"multi_layer_null_layer_quads_calls\": ").append(multiLayerNullLayerQuadsCalls.get()).append(",\n");
            sb.append("    \"multi_layer_use_ao_calls\": ").append(multiLayerUseAoCalls.get()).append(",\n");
            sb.append("    \"bewlr_render_calls\": ").append(bewlrRenderCalls.get()).append(",\n");
            sb.append("    \"probe_entity_render_calls\": ").append(probeEntityRenderCalls.get()).append("\n");
            sb.append("  },\n");
            sb.append("  \"render_level_stages\": {\n");
            int si = 0;
            for (Map.Entry<String, Integer> e : stages.entrySet()) {
                sb.append("    ").append(jsonStr(e.getKey())).append(": ").append(e.getValue());
                if (++si < stages.size()) sb.append(",");
                sb.append("\n");
            }
            sb.append("  },\n");
            sb.append("  \"loaded_forge_mod_ids\": [");
            for (int i = 0; i < loadedModIds.size(); i++) {
                if (i > 0) sb.append(", ");
                sb.append(jsonStr(loadedModIds.get(i)));
            }
            sb.append("]\n");
            sb.append("}\n");

            Path outDir = Path.of(OUT_DIR_PROP);
            Files.createDirectories(outDir);
            Files.writeString(outDir.resolve("telemetry.json"), sb.toString(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            LOGGER.error("[RENDERPROBE] Failed writing telemetry", e);
        }
    }

    private static String jsonStr(String s) {
        if (s == null) return "null";
        StringBuilder sb = new StringBuilder(s.length() + 2);
        sb.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20) sb.append(String.format("\\u%04x", (int) c));
                    else sb.append(c);
                }
            }
        }
        sb.append('"');
        return sb.toString();
    }
}
