package io.github.lijiahua1024.rotcennoc.testmods.render.client;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.mojang.blaze3d.shaders.Program;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import io.github.lijiahua1024.rotcennoc.testmods.render.mixin.MinecraftInvoker;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.fabricmc.fabric.impl.client.rendering.FabricShaderProgram;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceProvider;
import net.minecraft.world.Difficulty;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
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

/**
 * Standalone Fabric client probe for Task 20 render conflict groups.
 */
public final class FabricRenderTestClient implements ClientModInitializer {
    private static final Logger LOGGER = LoggerFactory.getLogger("artynis_fabric_render");
    private static final Set<String> KNOWN_GROUPS = Set.of("c20_use_item", "c20_game_render", "c20_shader");
    private static final Set<String> WORLD_GROUPS = Set.of("c20_use_item");
    private static final double STAND_X = 10.5;
    private static final double STAND_Z = 10.5;

    private Set<String> activeGroups = Set.of();
    private final Map<String, JsonObject> results = new LinkedHashMap<>();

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

        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            if (!finished) {
                tickSafely(mc, outProp);
            }
        });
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
            if (stand != null) {
                if (activeGroups.contains("c20_use_item")) {
                    results.put("c20_use_item", runUseItemProbe(mc, stand));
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

            // Pass 1: probe observes locals without cancelling -> Fabric UseEntityCallback fires and returns SUCCESS
            RenderProbeState.useEntityProbeActive = true;
            RenderProbeState.useEntityProbeCancel = false;
            ((MinecraftInvoker) mc).artynis$invokeStartUseItem();

            int probeHitsAfterPass1 = RenderProbeState.useEntityProbeHits.size();
            int apiHitsAfterPass1 = RenderProbeState.useEntityApiHits.size();

            // Pass 2: probe observes locals and cancels -> Fabric UseEntityCallback must NOT fire a second time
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
