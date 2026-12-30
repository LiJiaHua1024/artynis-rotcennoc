package io.github.lijiahua1024.rotcennoc.testmods.render.client;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.mojang.blaze3d.shaders.Program;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import io.github.lijiahua1024.rotcennoc.testmods.render.mixin.MinecraftInvoker;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.model.loading.v1.ModelLoadingPlugin;
import net.fabricmc.fabric.api.client.render.fluid.v1.FluidRenderHandler;
import net.fabricmc.fabric.api.client.render.fluid.v1.FluidRenderHandlerRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.fabricmc.fabric.api.renderer.v1.model.ForwardingBakedModel;
import net.fabricmc.fabric.api.renderer.v1.render.RenderContext;
import net.fabricmc.fabric.impl.client.rendering.FabricShaderProgram;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.renderer.ChunkBufferBuilderPack;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.ViewArea;
import net.minecraft.client.renderer.chunk.ChunkRenderDispatcher;
import net.minecraft.client.renderer.chunk.RenderRegionCache;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.client.resources.model.ModelResourceLocation;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceProvider;
import net.minecraft.tags.TagKey;
import net.minecraft.util.RandomSource;
import net.minecraft.world.Difficulty;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.ColorResolver;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraft.world.level.lighting.LevelLightEngine;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.level.material.WaterFluid;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Standalone Fabric client probe for Task 20 render conflict groups.
 */
public final class FabricRenderTestClient implements ClientModInitializer {
    private static final Logger LOGGER = LoggerFactory.getLogger("artynis_fabric_render");
    private static final Set<String> KNOWN_GROUPS = Set.of(
            "c20_use_item",
            "c20_game_render",
            "c20_shader",
            "c20_level_render",
            "c20_liquid",
            "c20_rebuild"
    );
    private static final Set<String> WORLD_GROUPS = Set.of(
            "c20_use_item",
            "c20_level_render",
            "c20_rebuild"
    );
    private static final double STAND_X = 10.5;
    private static final double STAND_Z = 10.5;
    private static final ModelResourceLocation EMERALD_MODEL_LOC =
            new ModelResourceLocation("minecraft", "emerald_block", "");

    private Set<String> activeGroups = Set.of();
    private final Map<String, JsonObject> results = new LinkedHashMap<>();
    private Fluid probeFluid;
    private Block probeTransparentBlock;

    private int titleTicks = 0;
    private boolean titleProbesDone = false;
    private boolean launchRequested = false;
    private int worldState = 0;
    private int waitTicks = 0;
    private boolean finished = false;

    @Override
    public void onInitializeClient() {
        String outProp = System.getProperty("artynis.render.out");
        if (outProp == null || outProp.isBlank()) {
            return;
        }
        activeGroups = parseGroups();
        if (activeGroups.isEmpty()) {
            return;
        }

        UseEntityCallback.EVENT.register((player, world, hand, entity, hitResult) -> {
            if (RenderProbeState.useEntityProbeActive && world.isClientSide) {
                RenderProbeState.useEntityApiHits.add(hand.name() + "|" + entity.getType());
                return InteractionResult.SUCCESS;
            }
            return InteractionResult.PASS;
        });

        WorldRenderEvents.START.register(ctx -> recordLevelEvent("START"));
        WorldRenderEvents.AFTER_SETUP.register(ctx -> recordLevelEvent("AFTER_SETUP"));
        WorldRenderEvents.BEFORE_ENTITIES.register(ctx -> recordLevelEvent("BEFORE_ENTITIES"));
        WorldRenderEvents.AFTER_ENTITIES.register(ctx -> recordLevelEvent("AFTER_ENTITIES"));
        WorldRenderEvents.BEFORE_BLOCK_OUTLINE.register((ctx, hit) -> {
            recordLevelEvent("BEFORE_BLOCK_OUTLINE");
            return true;
        });
        WorldRenderEvents.BLOCK_OUTLINE.register((ctx, outlineCtx) -> {
            recordLevelEvent("BLOCK_OUTLINE");
            return true;
        });
        WorldRenderEvents.BEFORE_DEBUG_RENDER.register(ctx -> recordLevelEvent("BEFORE_DEBUG_RENDER"));
        WorldRenderEvents.AFTER_TRANSLUCENT.register(ctx -> recordLevelEvent("AFTER_TRANSLUCENT"));
        WorldRenderEvents.LAST.register(ctx -> recordLevelEvent("LAST"));
        WorldRenderEvents.END.register(ctx -> recordLevelEvent("END"));

        if (activeGroups.contains("c20_liquid")) {
            probeFluid = Registry.register(
                    BuiltInRegistries.FLUID,
                    new ResourceLocation("artynis_fabric_render", "probe_fluid"),
                    new WaterFluid.Source() {
                        @Override
                        public boolean isSame(Fluid other) {
                            return other == this;
                        }
                    }
            );
            probeTransparentBlock = Registry.register(
                    BuiltInRegistries.BLOCK,
                    new ResourceLocation("artynis_fabric_render", "probe_transparent_block"),
                    new Block(BlockBehaviour.Properties.copy(Blocks.GLASS).noOcclusion())
            );
        }

        if (activeGroups.contains("c20_rebuild")) {
            ModelLoadingPlugin.register(pluginContext ->
                    pluginContext.modifyModelAfterBake().register((model, context) -> {
                        if (model != null && EMERALD_MODEL_LOC.equals(context.id())) {
                            return new IndigoProbeBakedModel(model);
                        }
                        return model;
                    })
            );
        }

        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            if (!finished) {
                tickSafely(mc, outProp);
            }
        });
    }

    private static void recordLevelEvent(String name) {
        if (RenderProbeState.levelRenderProbeActive) {
            RenderProbeState.levelApiEvents.add(name);
        }
    }

    private void tickSafely(Minecraft mc, String outProp) {
        try {
            tick(mc, outProp);
        } catch (Throwable t) {
            LOGGER.error("[RENDER-FABRIC-CLIENT] failed", t);
            JsonObject err = new JsonObject();
            err.addProperty("error", t.getClass().getName() + ": " + t.getMessage());
            writeReport(outProp, err);
            finished = true;
            mc.stop();
        }
    }

    private void tick(Minecraft mc, String outProp) throws Exception {
        if (!titleProbesDone) {
            if (mc.getOverlay() != null || !(mc.screen instanceof TitleScreen)) {
                return;
            }
            titleTicks++;
            if (titleTicks < 3) {
                return;
            }
            if (activeGroups.contains("c20_game_render")) {
                results.put("c20_game_render", runGameRenderProbe(mc));
            }
            if (activeGroups.contains("c20_shader")) {
                results.put("c20_shader", runShaderProbe(mc));
            }
            if (activeGroups.contains("c20_liquid")) {
                results.put("c20_liquid", runLiquidProbe(mc));
            }
            titleProbesDone = true;

            boolean needsWorld = activeGroups.stream().anyMatch(WORLD_GROUPS::contains);
            if (!needsWorld) {
                finishAndStop(mc, outProp);
                return;
            }
        }

        if (mc.player == null || mc.level == null || mc.gameMode == null) {
            if (!launchRequested && mc.getOverlay() == null && mc.screen instanceof TitleScreen) {
                launchRequested = true;
                launchFlatWorld(mc, "render-test-fabric", 20261229L);
            }
            return;
        }

        if (worldState == 0) {
            mc.player.setPos(STAND_X, -60.0, STAND_Z - 2.0);
            mc.player.setDeltaMovement(Vec3.ZERO);
            MinecraftServer server = mc.getSingleplayerServer();
            if (server == null) {
                return;
            }
            server.execute(() -> {
                ServerLevel level = server.overworld();
                ArmorStand stand = EntityType.ARMOR_STAND.create(level);
                if (stand == null) {
                    throw new IllegalStateException("failed to create armor stand");
                }
                stand.moveTo(STAND_X, -60.0, STAND_Z, 0.0f, 0.0f);
                stand.setNoGravity(true);
                stand.setInvulnerable(true);
                level.addFreshEntity(stand);
            });
            worldState = 1;
            return;
        }

        if (worldState == 1) {
            waitTicks++;
            Entity stand = findArmorStand(mc);
            if (stand != null && waitTicks >= 5) {
                if (activeGroups.contains("c20_use_item")) {
                    results.put("c20_use_item", runUseItemProbe(mc, stand));
                }
                if (activeGroups.contains("c20_level_render")) {
                    results.put("c20_level_render", runLevelRenderProbe(mc));
                }
                if (activeGroups.contains("c20_rebuild")) {
                    results.put("c20_rebuild", runRebuildProbe(mc));
                }
                worldState = 2;
                finishAndStop(mc, outProp);
                return;
            }
            if (waitTicks > 200) {
                throw new IllegalStateException("armor stand did not synchronize in render-test-fabric");
            }
        }
    }

    private JsonObject runUseItemProbe(Minecraft mc, Entity stand) {
        RenderProbeState.resetUseItem();
        HitResult prevHit = mc.hitResult;
        ItemStack prevMain = mc.player.getItemInHand(InteractionHand.MAIN_HAND).copy();
        ItemStack prevOff = mc.player.getItemInHand(InteractionHand.OFF_HAND).copy();
        try {
            mc.gameMode.stopDestroyBlock();
            mc.player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            mc.player.setItemInHand(InteractionHand.OFF_HAND, ItemStack.EMPTY);
            mc.hitResult = new EntityHitResult(stand, stand.position());

            RenderProbeState.useEntityProbeActive = true;
            RenderProbeState.useEntityProbeCancel = false;
            ((MinecraftInvoker) mc).artynis$invokeStartUseItem();

            int probeHitsAfterPass1 = RenderProbeState.useEntityProbeHits.size();
            int apiHitsAfterPass1 = RenderProbeState.useEntityApiHits.size();

            RenderProbeState.useEntityProbeCancel = true;
            ((MinecraftInvoker) mc).artynis$invokeStartUseItem();

            int probeHitsAfterPass2 = RenderProbeState.useEntityProbeHits.size();
            int apiHitsAfterPass2 = RenderProbeState.useEntityApiHits.size();

            JsonObject out = new JsonObject();
            out.add("probe_hits", toJsonArray(RenderProbeState.useEntityProbeHits));
            out.add("api_hits", toJsonArray(RenderProbeState.useEntityApiHits));
            out.addProperty("probe_hits_pass1", probeHitsAfterPass1);
            out.addProperty("api_hits_pass1", apiHitsAfterPass1);
            out.addProperty("probe_hits_pass2", probeHitsAfterPass2);
            out.addProperty("api_hits_pass2", apiHitsAfterPass2);
            boolean ok = probeHitsAfterPass1 == 1
                    && apiHitsAfterPass1 == 1
                    && probeHitsAfterPass2 == 2
                    && apiHitsAfterPass2 == 1;
            out.addProperty("ok", ok);
            return out;
        } finally {
            RenderProbeState.resetUseItem();
            mc.hitResult = prevHit;
            mc.player.setItemInHand(InteractionHand.MAIN_HAND, prevMain);
            mc.player.setItemInHand(InteractionHand.OFF_HAND, prevOff);
        }
    }

    private JsonObject runGameRenderProbe(Minecraft mc) {
        RenderProbeState.resetGameRender();
        Screen prevScreen = mc.screen;
        int[] apiBefore = {0};
        int[] apiAfter = {0};
        int[] screenRender = {0};
        List<String> order = new ArrayList<>();

        Screen probeScreen = new Screen(Component.literal("Task20ProbeScreen")) {
            @Override
            public void render(GuiGraphics gg, int mouseX, int mouseY, float partialTick) {
                screenRender[0]++;
                order.add("screen_render");
                RenderProbeState.gameRenderTrace.add("screen_render");
                super.render(gg, mouseX, mouseY, partialTick);
            }
        };

        try {
            mc.setScreen(probeScreen);
            ScreenEvents.beforeRender(probeScreen).register((screen, drawContext, mouseX, mouseY, tickDelta) -> {
                apiBefore[0]++;
                order.add("api_before");
            });
            ScreenEvents.afterRender(probeScreen).register((screen, drawContext, mouseX, mouseY, tickDelta) -> {
                apiAfter[0]++;
                order.add("api_after");
            });

            RenderProbeState.gameRenderProbeActive = true;
            mc.gameRenderer.render(0.5f, 0L, false);
            RenderProbeState.gameRenderProbeActive = false;

            int idxProbeBefore = RenderProbeState.gameRenderTrace.indexOf("probe_before");
            int idxScreen = RenderProbeState.gameRenderTrace.indexOf("screen_render");
            int idxProbeAfter = RenderProbeState.gameRenderTrace.indexOf("probe_after");

            boolean probeOrderOk = idxProbeBefore >= 0 && idxScreen > idxProbeBefore && idxProbeAfter > idxScreen;
            boolean apiOrderOk = List.of("api_before", "screen_render", "api_after").equals(order);

            JsonObject out = new JsonObject();
            out.addProperty("probe_before_count", RenderProbeState.gameRenderBeforeCount);
            out.addProperty("probe_after_count", RenderProbeState.gameRenderAfterCount);
            out.addProperty("probe_locals_non_null", RenderProbeState.gameRenderLocalsNonNull);
            out.addProperty("probe_order_ok", probeOrderOk);
            out.addProperty("api_before_count", apiBefore[0]);
            out.addProperty("api_after_count", apiAfter[0]);
            out.addProperty("screen_render_count", screenRender[0]);
            out.addProperty("api_order_ok", apiOrderOk);
            boolean ok = RenderProbeState.gameRenderBeforeCount == 1
                    && RenderProbeState.gameRenderAfterCount == 1
                    && RenderProbeState.gameRenderLocalsNonNull
                    && probeOrderOk
                    && apiBefore[0] == 1
                    && apiAfter[0] == 1
                    && screenRender[0] == 1
                    && apiOrderOk;
            out.addProperty("ok", ok);
            return out;
        } finally {
            RenderProbeState.resetGameRender();
            mc.setScreen(prevScreen);
        }
    }

    private JsonObject runShaderProbe(Minecraft mc) throws IOException {
        RenderProbeState.resetShader();
        String shaderKey = "artynis_fabric_render:probe_shader";
        Program.Type.VERTEX.getPrograms().remove(shaderKey);
        Program.Type.FRAGMENT.getPrograms().remove(shaderKey);

        List<String> requested = new ArrayList<>();
        ResourceProvider base = mc.getResourceManager();
        ResourceProvider recordingProvider = id -> {
            requested.add(id.toString());
            Optional<Resource> res = base.getResource(id);
            return res;
        };

        FabricShaderProgram shader = null;
        try {
            RenderProbeState.shaderProbeActive = true;
            shader = new FabricShaderProgram(
                    recordingProvider,
                    new ResourceLocation("artynis_fabric_render", "probe_shader"),
                    DefaultVertexFormat.POSITION
            );
            RenderProbeState.shaderProbeActive = false;

            boolean linked = shader.getId() > 0
                    && shader.getVertexProgram() != null
                    && shader.getFragmentProgram() != null;
            String shaderName = shader.getName();

            JsonObject out = new JsonObject();
            out.addProperty("shader_name", shaderName);
            out.addProperty("linked", linked);
            out.add("requested_resources", toJsonArray(requested));
            out.addProperty("ctor_arg_hits", RenderProbeState.shaderCtorArgHits);
            out.add("stage_var_types", toJsonArray(RenderProbeState.shaderStageVarTypes));
            out.add("import_var_hits", toJsonArray(RenderProbeState.shaderImportVarHits));

            boolean ok = linked
                    && shaderKey.equals(shaderName)
                    && RenderProbeState.shaderCtorArgHits == 1
                    && List.of("VERTEX", "FRAGMENT").equals(RenderProbeState.shaderStageVarTypes)
                    && List.of("rel:probe_rel", "inc:probe_inc").equals(RenderProbeState.shaderImportVarHits)
                    && requested.contains("artynis_fabric_render:shaders/core/probe_shader.json")
                    && requested.contains("artynis_fabric_render:shaders/core/probe_shader.vsh")
                    && requested.contains("artynis_fabric_render:shaders/core/probe_rel.glsl")
                    && requested.contains("artynis_fabric_render:shaders/core/probe_shader.fsh")
                    && requested.contains("artynis_fabric_render:shaders/include/probe_inc.glsl");
            out.addProperty("ok", ok);
            return out;
        } finally {
            RenderProbeState.resetShader();
            if (shader != null) {
                shader.close();
            }
            Program.Type.VERTEX.getPrograms().remove(shaderKey);
            Program.Type.FRAGMENT.getPrograms().remove(shaderKey);
        }
    }

    private JsonObject runLevelRenderProbe(Minecraft mc) {
        RenderProbeState.resetLevelRender();
        HitResult prevHit = mc.hitResult;
        BlockPos outlinePos = new BlockPos(10, -61, 10);
        try {
            mc.hitResult = new BlockHitResult(Vec3.atCenterOf(outlinePos), Direction.UP, outlinePos, false);
            Camera camera = mc.gameRenderer.getMainCamera();
            camera.setup(mc.level, mc.getCameraEntity() != null ? mc.getCameraEntity() : mc.player, false, false, 0.5f);
            Matrix4f proj = mc.gameRenderer.getProjectionMatrix(70.0);
            PoseStack ps = new PoseStack();
            ps.mulPose(Axis.XP.rotationDegrees(camera.getXRot()));
            ps.mulPose(Axis.YP.rotationDegrees(camera.getYRot() + 180.0f));
            mc.levelRenderer.prepareCullFrustum(ps, camera.getPosition(), proj);

            RenderProbeState.levelRenderProbeActive = true;
            mc.levelRenderer.renderLevel(
                    ps,
                    0.5f,
                    0L,
                    true,
                    camera,
                    mc.gameRenderer,
                    mc.gameRenderer.lightTexture(),
                    proj
            );
            RenderProbeState.levelRenderProbeActive = false;

            List<String> expectedEvents = List.of(
                    "START",
                    "AFTER_SETUP",
                    "BEFORE_ENTITIES",
                    "AFTER_ENTITIES",
                    "BEFORE_BLOCK_OUTLINE",
                    "BLOCK_OUTLINE",
                    "BEFORE_DEBUG_RENDER",
                    "AFTER_TRANSLUCENT",
                    "LAST",
                    "END"
            );

            JsonObject out = new JsonObject();
            out.addProperty("block_entities_anchor_hits", RenderProbeState.levelBlockEntitiesAnchorHits);
            out.addProperty("particle_anchor_hits", RenderProbeState.levelParticleAnchorHits);
            out.addProperty("chunk_debug_anchor_hits", RenderProbeState.levelChunkDebugAnchorHits);
            out.add("api_events", toJsonArray(RenderProbeState.levelApiEvents));
            boolean ok = RenderProbeState.levelBlockEntitiesAnchorHits == 1
                    && RenderProbeState.levelParticleAnchorHits == 1
                    && RenderProbeState.levelChunkDebugAnchorHits == 1
                    && expectedEvents.equals(RenderProbeState.levelApiEvents);
            out.addProperty("ok", ok);
            return out;
        } finally {
            RenderProbeState.resetLevelRender();
            mc.hitResult = prevHit;
        }
    }

    private JsonObject runLiquidProbe(Minecraft mc) {
        RenderProbeState.resetLiquid();
        var atlas = mc.getTextureAtlas(TextureAtlas.LOCATION_BLOCKS);
        TextureAtlasSprite stillSprite = atlas.apply(new ResourceLocation("minecraft", "block/stone"));
        TextureAtlasSprite flowingSprite = atlas.apply(new ResourceLocation("minecraft", "block/dirt"));
        TextureAtlasSprite overlaySprite = atlas.apply(new ResourceLocation("minecraft", "block/diamond_block"));

        Fluid customFluid = this.probeFluid;
        Block customTransparentBlock = this.probeTransparentBlock;
        FluidRenderHandler handler = new FluidRenderHandler() {
            private final TextureAtlasSprite[] sprites = new TextureAtlasSprite[]{stillSprite, flowingSprite, overlaySprite};

            @Override
            public TextureAtlasSprite[] getFluidSprites(BlockAndTintGetter view, BlockPos pos, FluidState state) {
                return sprites;
            }

            @Override
            public int getFluidColor(BlockAndTintGetter view, BlockPos pos, FluidState state) {
                return 0x336699;
            }
        };

        FluidRenderHandlerRegistry.INSTANCE.register(customFluid, handler);
        FluidRenderHandlerRegistry.INSTANCE.setBlockTransparency(customTransparentBlock, true);

        BlockPos origin = new BlockPos(0, 64, 0);
        BlockPos eastPos = origin.east();
        FluidState customFluidState = customFluid.defaultFluidState();
        BlockState waterBlockState = Blocks.WATER.defaultBlockState();
        BlockState eastState = customTransparentBlock.defaultBlockState();

        BlockAndTintGetter view = new BlockAndTintGetter() {
            @Override
            public float getShade(Direction direction, boolean shade) {
                return 1.0f;
            }

            @Override
            public LevelLightEngine getLightEngine() {
                return null;
            }

            @Override
            public int getBrightness(LightLayer type, BlockPos pos) {
                return 15;
            }

            @Override
            public int getBlockTint(BlockPos pos, ColorResolver colorResolver) {
                return 0x00FF00;
            }

            @Override
            public BlockEntity getBlockEntity(BlockPos pos) {
                return null;
            }

            @Override
            public BlockState getBlockState(BlockPos pos) {
                if (pos.equals(origin)) {
                    return waterBlockState;
                }
                if (pos.equals(eastPos)) {
                    return eastState;
                }
                return Blocks.AIR.defaultBlockState();
            }

            @Override
            public FluidState getFluidState(BlockPos pos) {
                if (pos.equals(origin)) {
                    return customFluidState;
                }
                return Fluids.EMPTY.defaultFluidState();
            }

            @Override
            public int getHeight() {
                return 256;
            }

            @Override
            public int getMinBuildHeight() {
                return 0;
            }
        };

        RecordingFluidVertexConsumer vc = new RecordingFluidVertexConsumer(stillSprite, flowingSprite, overlaySprite);
        try {
            RenderProbeState.liquidProbeThread = Thread.currentThread();
            mc.getBlockRenderer().renderLiquid(origin, view, vc, waterBlockState, customFluidState);
            RenderProbeState.liquidProbeThread = null;

            JsonObject out = new JsonObject();
            out.addProperty("same_fluid_anchor_hits", RenderProbeState.liquidSameFluidAnchorHits);
            out.addProperty("tint_const_anchor_hits", RenderProbeState.liquidTintConstAnchorHits);
            out.addProperty("vertex_count", vc.vertexCount);
            out.addProperty("used_still_sprite", vc.usedStill);
            out.addProperty("used_flowing_sprite", vc.usedFlowing);
            out.addProperty("used_overlay_sprite", vc.usedOverlay);
            out.addProperty("rgba_color", vc.firstRgba);
            boolean ok = RenderProbeState.liquidSameFluidAnchorHits == 1
                    && RenderProbeState.liquidTintConstAnchorHits == 1
                    && vc.vertexCount > 0
                    && vc.usedStill
                    && vc.usedFlowing
                    && vc.usedOverlay
                    && "51,102,153,255".equals(vc.firstRgba);
            out.addProperty("ok", ok);
            return out;
        } finally {
            RenderProbeState.resetLiquid();
        }
    }

    @SuppressWarnings("unchecked")
    private JsonObject runRebuildProbe(Minecraft mc) throws Exception {
        RenderProbeState.resetRebuild();
        BlockPos emeraldPos = new BlockPos(10, -59, 10);
        BlockState prevState = mc.level.getBlockState(emeraldPos);
        ChunkBufferBuilderPack pack = new ChunkBufferBuilderPack();
        try {
            mc.level.setBlock(emeraldPos, Blocks.EMERALD_BLOCK.defaultBlockState(), 3);
            ChunkRenderDispatcher.RenderChunk targetChunk = findRenderChunkContaining(mc.levelRenderer, emeraldPos);
            if (targetChunk == null) {
                throw new IllegalStateException("No RenderChunk found containing " + emeraldPos);
            }

            Method createCompileTask = findSingleParamMethod(targetChunk.getClass(), RenderRegionCache.class);
            Object rebuildTask = createCompileTask.invoke(targetChunk, new RenderRegionCache());
            Method compileMethod = findCompileMethod(rebuildTask.getClass());

            RenderProbeState.rebuildProbeThread = Thread.currentThread();
            Object compileResults = compileMethod.invoke(rebuildTask, 0.0f, 0.0f, 0.0f, pack);
            RenderProbeState.rebuildProbeThread = null;

            Map<RenderType, BufferBuilder.RenderedBuffer> renderedLayers = extractRenderedLayers(compileResults);
            boolean hasSolidLayer = renderedLayers.containsKey(RenderType.solid());
            for (BufferBuilder.RenderedBuffer rb : renderedLayers.values()) {
                rb.release();
            }

            JsonObject out = new JsonObject();
            out.addProperty("between_closed_hits", RenderProbeState.rebuildBetweenClosedHits);
            out.addProperty("locals_non_null", RenderProbeState.rebuildLocalsNonNull);
            out.addProperty("clear_cache_hits", RenderProbeState.rebuildClearCacheHits);
            out.addProperty("indigo_emit_hits", RenderProbeState.rebuildIndigoEmitHits);
            out.addProperty("has_solid_layer", hasSolidLayer);
            boolean ok = RenderProbeState.rebuildBetweenClosedHits == 1
                    && RenderProbeState.rebuildLocalsNonNull
                    && RenderProbeState.rebuildClearCacheHits == 1
                    && RenderProbeState.rebuildIndigoEmitHits == 1
                    && hasSolidLayer;
            out.addProperty("ok", ok);
            return out;
        } finally {
            RenderProbeState.resetRebuild();
            pack.discardAll();
            mc.level.setBlock(emeraldPos, prevState, 3);
        }
    }

    private static ChunkRenderDispatcher.RenderChunk findRenderChunkContaining(LevelRenderer lr, BlockPos pos) throws Exception {
        int secX = pos.getX() & ~15;
        int secY = pos.getY() & ~15;
        int secZ = pos.getZ() & ~15;
        ViewArea viewArea = null;
        for (Field f : LevelRenderer.class.getDeclaredFields()) {
            if (ViewArea.class.isAssignableFrom(f.getType())) {
                f.setAccessible(true);
                viewArea = (ViewArea) f.get(lr);
                break;
            }
        }
        if (viewArea == null) {
            return null;
        }
        for (Field f : ViewArea.class.getDeclaredFields()) {
            if (f.getType() == ChunkRenderDispatcher.RenderChunk[].class) {
                f.setAccessible(true);
                ChunkRenderDispatcher.RenderChunk[] chunks = (ChunkRenderDispatcher.RenderChunk[]) f.get(viewArea);
                if (chunks != null) {
                    for (ChunkRenderDispatcher.RenderChunk rc : chunks) {
                        BlockPos o = rc.getOrigin();
                        if (o.getX() == secX && o.getY() == secY && o.getZ() == secZ) {
                            return rc;
                        }
                    }
                }
            }
        }
        return null;
    }

    private static Method findSingleParamMethod(Class<?> owner, Class<?> paramType) throws NoSuchMethodException {
        for (Method m : owner.getDeclaredMethods()) {
            Class<?>[] pt = m.getParameterTypes();
            if (pt.length == 1 && pt[0] == paramType && m.getReturnType() != void.class) {
                m.setAccessible(true);
                return m;
            }
        }
        throw new NoSuchMethodException("No non-void method(" + paramType.getSimpleName() + ") on " + owner.getName());
    }

    private static Method findCompileMethod(Class<?> owner) throws NoSuchMethodException {
        for (Method m : owner.getDeclaredMethods()) {
            Class<?>[] pt = m.getParameterTypes();
            if (pt.length == 4
                    && pt[0] == float.class
                    && pt[1] == float.class
                    && pt[2] == float.class
                    && pt[3] == ChunkBufferBuilderPack.class) {
                m.setAccessible(true);
                return m;
            }
        }
        throw new NoSuchMethodException("No compile(float,float,float,ChunkBufferBuilderPack) on " + owner.getName());
    }

    @SuppressWarnings("unchecked")
    private static Map<RenderType, BufferBuilder.RenderedBuffer> extractRenderedLayers(Object compileResults) throws Exception {
        for (Field f : compileResults.getClass().getDeclaredFields()) {
            if (Map.class.isAssignableFrom(f.getType())) {
                f.setAccessible(true);
                return (Map<RenderType, BufferBuilder.RenderedBuffer>) f.get(compileResults);
            }
        }
        throw new IllegalStateException("No Map field in " + compileResults.getClass().getName());
    }

    private static final class IndigoProbeBakedModel extends ForwardingBakedModel {
        IndigoProbeBakedModel(BakedModel original) {
            this.wrapped = original;
        }

        @Override
        public boolean isVanillaAdapter() {
            return false;
        }

        @Override
        public void emitBlockQuads(BlockAndTintGetter blockView, BlockState state, BlockPos pos,
                                   Supplier<RandomSource> randomSupplier, RenderContext context) {
            if (Thread.currentThread() == RenderProbeState.rebuildProbeThread) {
                RenderProbeState.rebuildIndigoEmitHits++;
            }
            super.emitBlockQuads(blockView, state, pos, randomSupplier, context);
        }
    }

    private static final class RecordingFluidVertexConsumer implements VertexConsumer {
        private final TextureAtlasSprite still;
        private final TextureAtlasSprite flowing;
        private final TextureAtlasSprite overlay;
        int vertexCount = 0;
        boolean usedStill = false;
        boolean usedFlowing = false;
        boolean usedOverlay = false;
        String firstRgba = "";

        RecordingFluidVertexConsumer(TextureAtlasSprite still, TextureAtlasSprite flowing, TextureAtlasSprite overlay) {
            this.still = still;
            this.flowing = flowing;
            this.overlay = overlay;
        }

        @Override
        public VertexConsumer vertex(double x, double y, double z) {
            return this;
        }

        @Override
        public VertexConsumer color(int r, int g, int b, int a) {
            if (firstRgba.isEmpty()) {
                firstRgba = r + "," + g + "," + b + "," + a;
            }
            return this;
        }

        @Override
        public VertexConsumer uv(float u, float v) {
            if (inSprite(still, u, v)) {
                usedStill = true;
            }
            if (inSprite(flowing, u, v)) {
                usedFlowing = true;
            }
            if (inSprite(overlay, u, v)) {
                usedOverlay = true;
            }
            return this;
        }

        private static boolean inSprite(TextureAtlasSprite s, float u, float v) {
            float eps = 1.0e-5f;
            return u >= s.getU0() - eps && u <= s.getU1() + eps
                    && v >= s.getV0() - eps && v <= s.getV1() + eps;
        }

        @Override
        public VertexConsumer overlayCoords(int u, int v) {
            return this;
        }

        @Override
        public VertexConsumer uv2(int u, int v) {
            return this;
        }

        @Override
        public VertexConsumer normal(float x, float y, float z) {
            return this;
        }

        @Override
        public void endVertex() {
            vertexCount++;
        }

        @Override
        public void defaultColor(int r, int g, int b, int a) {
        }

        @Override
        public void unsetDefaultColor() {
        }
    }

    private void finishAndStop(Minecraft mc, String outProp) {
        JsonObject root = new JsonObject();
        for (Map.Entry<String, JsonObject> e : results.entrySet()) {
            root.add(e.getKey(), e.getValue());
        }
        writeReport(outProp, root);
        finished = true;
        mc.stop();
    }

    private static Entity findArmorStand(Minecraft mc) {
        for (Entity entity : mc.level.entitiesForRendering()) {
            if (entity instanceof ArmorStand
                    && Math.abs(entity.getX() - STAND_X) < 0.01
                    && Math.abs(entity.getZ() - STAND_Z) < 0.01) {
                return entity;
            }
        }
        return null;
    }

    private static JsonArray toJsonArray(List<String> list) {
        JsonArray arr = new JsonArray();
        for (String s : list) {
            arr.add(s);
        }
        return arr;
    }

    private static void writeReport(String outProp, JsonObject root) {
        try {
            Path outPath = Path.of(outProp);
            if (outPath.getParent() != null) {
                Files.createDirectories(outPath.getParent());
            }
            Files.writeString(
                    outPath,
                    new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create().toJson(root),
                    StandardCharsets.UTF_8
            );
            LOGGER.info("[RENDER-FABRIC-CLIENT] wrote report -> {}", outPath);
        } catch (Throwable t) {
            throw new RuntimeException("failed to write render client report", t);
        }
    }

    private static void launchFlatWorld(Minecraft mc, String worldName, long seed) {
        LevelSettings settings = new LevelSettings(
                worldName, GameType.CREATIVE, false, Difficulty.PEACEFUL,
                true, new GameRules(), WorldDataConfiguration.DEFAULT);
        WorldOptions options = new WorldOptions(seed, false, false);
        mc.createWorldOpenFlows().createFreshLevel(
                worldName, settings, options,
                regAccess -> regAccess.registryOrThrow(Registries.WORLD_PRESET)
                        .getHolderOrThrow(WorldPresets.FLAT)
                        .value()
                        .createWorldDimensions());
    }

    private static Set<String> parseGroups() {
        String csv = System.getProperty("artynis.render.groups", "all");
        Set<String> groups = new LinkedHashSet<>();
        for (String part : Arrays.asList(csv.split(","))) {
            String trimmed = part.trim();
            if (!trimmed.isEmpty()) {
                groups.add(trimmed);
            }
        }
        if (groups.contains("all")) {
            return new LinkedHashSet<>(KNOWN_GROUPS);
        }
        groups.retainAll(KNOWN_GROUPS);
        return groups;
    }
}
