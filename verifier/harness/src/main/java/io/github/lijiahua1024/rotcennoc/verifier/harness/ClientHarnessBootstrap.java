package io.github.lijiahua1024.rotcennoc.verifier.harness;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexSorting;
import net.minecraft.client.KeyboardHandler;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.GenericDirtMessageScreen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.inventory.tooltip.TooltipRenderUtil;
import net.minecraft.client.particle.ParticleEngine;
import net.minecraft.client.sounds.SoundEngine;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraftforge.client.event.sound.PlaySoundEvent;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import org.joml.Matrix4f;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.InputStream;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Client-only bootstrap registered solely when {@code FMLEnvironment.dist == Dist.CLIENT} and
 * {@code -Drotcennoc.verifier.client.out} is set. Never class-loaded on dedicated servers.
 */
public final class ClientHarnessBootstrap {
    private static final Logger LOGGER = LoggerFactory.getLogger("rotcennoc_client_verifier");
    private static final String PROBE_WORLD = "rotcennoc_client_probe_world";

    private static volatile boolean initialized = false;
    private static boolean titleReady = false;
    private static int titleWaitTicks = 0;
    private static boolean worldCreateIssued = false;
    private static boolean worldEntered = false;
    private static int worldTicks = 0;
    private static boolean finished = false;
    private static JsonObject probeReport;

    private ClientHarnessBootstrap() {
    }

    public static void init() {
        if (initialized) {
            return;
        }
        initialized = true;
        MinecraftForge.EVENT_BUS.addListener(ClientHarnessBootstrap::onClientTick);
        LOGGER.info("ClientHarnessBootstrap registered (phase={})",
                System.getProperty("rotcennoc.verifier.client.phase", "main"));
    }

    private static void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END || finished) {
            return;
        }
        String phase = System.getProperty("rotcennoc.verifier.client.phase", "main");
        if (!"probe".equals(phase)) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        Path outDir = Path.of(System.getProperty("rotcennoc.verifier.client.out"));
        long seed = Long.parseLong(System.getProperty("rotcennoc.verifier.client.seed", "20261226"));

        try {
            if (!titleReady) {
                if (mc.getOverlay() == null && mc.screen instanceof TitleScreen) {
                    titleWaitTicks++;
                    if (titleWaitTicks >= 2) {
                        titleReady = true;
                        probeReport = new JsonObject();
                        Files.createDirectories(outDir);
                        runTitlePhaseProbes(mc, outDir, probeReport);
                        worldCreateIssued = true;
                        launchFlatWorld(mc, PROBE_WORLD, seed);
                    }
                }
                return;
            }

            if (worldCreateIssued && mc.level != null && mc.player != null) {
                if (!worldEntered) {
                    worldEntered = true;
                    mc.player.setPos(0.5, -60.0, 0.5);
                    mc.player.setYRot(0.0f);
                    mc.player.setXRot(15.0f);
                    mc.player.yRotO = 0.0f;
                    mc.player.xRotO = 15.0f;
                    if (mc.getSingleplayerServer() != null) {
                        mc.getSingleplayerServer().execute(() -> {
                            var srv = mc.getSingleplayerServer();
                            if (srv != null) {
                                var lvl = srv.overworld();
                                var rules = srv.getGameRules();
                                rules.getRule(GameRules.RULE_DOMOBSPAWNING).set(false, srv);
                                rules.getRule(GameRules.RULE_DAYLIGHT).set(false, srv);
                                rules.getRule(GameRules.RULE_WEATHER_CYCLE).set(false, srv);
                                rules.getRule(GameRules.RULE_RANDOMTICKING).set(0, srv);
                                lvl.setDayTime(6000L);
                            }
                        });
                    }
                }
                worldTicks++;
                if (worldTicks >= 20) {
                    finished = true;
                    captureWorldProbe(mc, outDir, probeReport);
                    boolean allOk = probeReport.get("agentOk").getAsBoolean()
                            && probeReport.get("offscreenRenderDeterministic").getAsBoolean()
                            && probeReport.get("soundHookFired").getAsBoolean()
                            && probeReport.get("worldRenderNonBlank").getAsBoolean();
                    probeReport.addProperty("passed", allOk);
                    Files.writeString(outDir.resolve("client-probe-report.json"),
                            new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create().toJson(probeReport),
                            StandardCharsets.UTF_8);
                    disconnectAndStop(mc);
                }
            }
        } catch (Throwable t) {
            finished = true;
            LOGGER.error("Client probe failed", t);
            try {
                Files.createDirectories(outDir);
                JsonObject err = probeReport != null ? probeReport : new JsonObject();
                err.addProperty("passed", false);
                err.addProperty("error", t.toString());
                Files.writeString(outDir.resolve("client-probe-report.json"),
                        new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create().toJson(err),
                        StandardCharsets.UTF_8);
            } catch (Throwable ignored) {
            }
            mc.stop();
        }
    }

    @SuppressWarnings("unchecked")
    private static void runTitlePhaseProbes(Minecraft mc, Path outDir, JsonObject report) throws Exception {
        report.addProperty("windowWidth", mc.getWindow().getWidth());
        report.addProperty("windowHeight", mc.getWindow().getHeight());
        report.addProperty("guiScale", mc.getWindow().getGuiScale());
        report.addProperty("glRenderer", RenderSystem.getApiDescription());

        // 1. Agent + ModLauncher ClassTransformer + JVMTI redefine probe on 5 client classes
        boolean agentOk = false;
        JsonObject agentObj = new JsonObject();
        try {
            Class<?>[] targets = new Class<?>[]{
                    Minecraft.class,
                    KeyboardHandler.class,
                    TooltipRenderUtil.class,
                    ParticleEngine.class,
                    SoundEngine.class
            };
            ClassLoader sysCl = ClassLoader.getSystemClassLoader();
            Class<?> agentCls = Class.forName("io.github.lijiahua1024.rotcennoc.verifier.agent.VerifierAgent", false, sysCl);
            Class<?> bcCls = Class.forName("io.github.lijiahua1024.rotcennoc.verifier.agent.BytecodeUtils", false, sysCl);

            Method initMl = agentCls.getMethod("initAndInspectModLauncher", Class.class);
            Map<String, Object> mlInfo = (Map<String, Object>) initMl.invoke(null, Minecraft.class);
            agentObj.add("modLauncher", new GsonBuilder().create().toJsonTree(mlInfo));

            String cliJarPath = System.getProperty("rotcennoc.verifier.client.probe.forgeClientJar", "");
            Method transformM = agentCls.getMethod("transformWithForge", String.class, byte[].class);
            Method getOrigM = agentCls.getMethod("getOriginalBytes", String.class);
            Method digestM = bcCls.getMethod("classBehaviorDigest", byte[].class);
            Method redefineM = agentCls.getMethod("redefine", Map.class);
            Method restoreM = agentCls.getMethod("restoreOriginals", List.class);
            Method verifyM = agentCls.getMethod("verifyRestoredBytecode", List.class);

            boolean allParity = true;
            JsonObject parity = new JsonObject();
            if (!cliJarPath.isBlank() && Files.exists(Path.of(cliJarPath))) {
                try (ZipFile zf = new ZipFile(cliJarPath)) {
                    for (Class<?> tc : targets) {
                        String internal = tc.getName().replace('.', '/');
                        JsonObject row = new JsonObject();
                        byte[] orig = (byte[]) getOrigM.invoke(null, internal);
                        ZipEntry ze = zf.getEntry(internal + ".class");
                        row.addProperty("origCaptured", orig != null);
                        if (orig != null && ze != null) {
                            byte[] raw;
                            try (InputStream is = zf.getInputStream(ze)) {
                                raw = is.readAllBytes();
                            }
                            byte[] trans = (byte[]) transformM.invoke(null, internal, raw);
                            String od = (String) digestM.invoke(null, (Object) orig);
                            String td = (String) digestM.invoke(null, (Object) trans);
                            boolean digestMatch = od.equals(td);
                            row.addProperty("transformedMatchesOrig", digestMatch);
                            row.addProperty("exactByteMatch", Arrays.equals(orig, trans));
                            if (!digestMatch) {
                                allParity = false;
                            }
                        } else {
                            allParity = false;
                        }
                        parity.add(internal, row);
                    }
                }
            } else {
                allParity = false;
            }
            agentObj.add("transformParity", parity);

            // Redefine + restore + verify on KeyboardHandler & TooltipRenderUtil
            boolean allRedef = true;
            JsonObject redefObj = new JsonObject();
            for (String internal : List.of(
                    "net/minecraft/client/KeyboardHandler",
                    "net/minecraft/client/gui/screens/inventory/tooltip/TooltipRenderUtil")) {
                byte[] orig = (byte[]) getOrigM.invoke(null, internal);
                Map<String, byte[]> m = new LinkedHashMap<>();
                m.put(internal, orig);
                redefineM.invoke(null, m);
                restoreM.invoke(null, List.of(internal));
                List<String> mism = (List<String>) verifyM.invoke(null, List.of(internal));
                redefObj.addProperty(internal, mism.isEmpty());
                if (!mism.isEmpty()) {
                    allRedef = false;
                }
            }
            agentObj.add("redefineRestoreOk", redefObj);
            agentOk = allParity && allRedef;
        } catch (Throwable t) {
            agentObj.addProperty("error", t.toString() + (t.getCause() != null ? " / " + t.getCause() : ""));
        }
        report.addProperty("agentOk", agentOk);
        report.add("agent", agentObj);

        // 2. Deterministic offscreen TextureTarget software rendering (2 back-to-back renders of TooltipRenderUtil)
        JsonObject render1 = renderTooltipOffscreen(mc, outDir.resolve("probe-tooltip-1.png"));
        JsonObject render2 = renderTooltipOffscreen(mc, outDir.resolve("probe-tooltip-2.png"));
        boolean det = render1.get("sha256").getAsString().equals(render2.get("sha256").getAsString())
                && render1.get("distinctColors").getAsInt() >= 3;
        report.addProperty("offscreenRenderDeterministic", det);
        report.add("offscreenRender1", render1);
        report.add("offscreenRender2", render2);

        // 3. SoundEngine + PlaySoundEvent probe
        AtomicInteger playCount = new AtomicInteger(0);
        String[] lastSoundName = new String[]{""};
        java.util.function.Consumer<PlaySoundEvent> soundListener = ev -> {
            playCount.incrementAndGet();
            lastSoundName[0] = ev.getName();
        };
        MinecraftForge.EVENT_BUS.addListener(soundListener);
        try {
            mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.STONE_BREAK, 1.0F));
        } finally {
            MinecraftForge.EVENT_BUS.unregister(soundListener);
        }
        report.addProperty("soundHookFired", playCount.get() > 0);
        report.addProperty("soundHookCount", playCount.get());
        report.addProperty("soundHookName", lastSoundName[0]);
    }

    private static JsonObject renderTooltipOffscreen(Minecraft mc, Path pngOut) throws Exception {
        int w = 320;
        int h = 180;
        RenderTarget target = new TextureTarget(w, h, true, Minecraft.ON_OSX);
        try {
            target.setClearColor(0.10f, 0.15f, 0.25f, 1.0f);
            target.clear(Minecraft.ON_OSX);
            target.bindWrite(true);

            Matrix4f savedProj = new Matrix4f(RenderSystem.getProjectionMatrix());
            VertexSorting savedSorting = RenderSystem.getVertexSorting();
            Matrix4f ortho = new Matrix4f().setOrtho(0.0F, (float) w, (float) h, 0.0F, 1000.0F, 21000.0F);
            RenderSystem.setProjectionMatrix(ortho, VertexSorting.ORTHOGRAPHIC_Z);

            PoseStack mv = RenderSystem.getModelViewStack();
            mv.pushPose();
            mv.setIdentity();
            mv.translate(0.0F, 0.0F, -11000.0F);
            RenderSystem.applyModelViewMatrix();

            GuiGraphics gg = new GuiGraphics(mc, mc.renderBuffers().bufferSource());
            TooltipRenderUtil.renderTooltipBackground(gg, 40, 30, 180, 70, 400,
                    0xF0100010, 0xF0100010, 0x505000FF, 0x5028007F);
            gg.flush();

            mv.popPose();
            RenderSystem.applyModelViewMatrix();
            RenderSystem.setProjectionMatrix(savedProj, savedSorting);

            try (NativeImage img = Screenshot.takeScreenshot(target)) {
                img.writeToFile(pngOut);
                return summarizeImage(img);
            }
        } finally {
            target.destroyBuffers();
            mc.getMainRenderTarget().bindWrite(true);
        }
    }

    private static void captureWorldProbe(Minecraft mc, Path outDir, JsonObject report) throws Exception {
        try (NativeImage img = Screenshot.takeScreenshot(mc.getMainRenderTarget())) {
            img.writeToFile(outDir.resolve("probe-world.png"));
            JsonObject summary = summarizeImage(img);
            report.add("worldRender", summary);
            report.addProperty("worldRenderNonBlank", summary.get("distinctColors").getAsInt() >= 2);
            report.addProperty("worldTicks", worldTicks);
            report.addProperty("playerY", mc.player != null ? mc.player.getY() : -999.0);
        }
    }

    private static JsonObject summarizeImage(NativeImage img) throws Exception {
        int w = img.getWidth();
        int h = img.getHeight();
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        java.util.HashSet<Integer> distinct = new java.util.HashSet<>();
        byte[] rowBuf = new byte[w * 4];
        long rSum = 0, gSum = 0, bSum = 0;
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int abgr = img.getPixelRGBA(x, y);
                int r = abgr & 0xFF;
                int g = (abgr >>> 8) & 0xFF;
                int b = (abgr >>> 16) & 0xFF;
                int a = (abgr >>> 24) & 0xFF;
                rSum += r;
                gSum += g;
                bSum += b;
                if (distinct.size() < 256) {
                    distinct.add(abgr);
                }
                int off = x * 4;
                rowBuf[off] = (byte) r;
                rowBuf[off + 1] = (byte) g;
                rowBuf[off + 2] = (byte) b;
                rowBuf[off + 3] = (byte) a;
            }
            md.update(rowBuf);
        }
        long pixels = (long) w * h;
        JsonObject out = new JsonObject();
        out.addProperty("width", w);
        out.addProperty("height", h);
        out.addProperty("sha256", HexFormat.of().formatHex(md.digest()));
        out.addProperty("distinctColors", distinct.size());
        out.addProperty("meanR", pixels > 0 ? (double) rSum / pixels : 0.0);
        out.addProperty("meanG", pixels > 0 ? (double) gSum / pixels : 0.0);
        out.addProperty("meanB", pixels > 0 ? (double) bSum / pixels : 0.0);
        JsonArray samples = new JsonArray();
        int[][] pts = {{0, 0}, {w / 2, h / 2}, {w / 4, h / 4}, {3 * w / 4, 3 * h / 4}};
        for (int[] pt : pts) {
            int px = Math.min(w - 1, Math.max(0, pt[0]));
            int py = Math.min(h - 1, Math.max(0, pt[1]));
            int abgr = img.getPixelRGBA(px, py);
            samples.add(String.format("(%d,%d)=#%02X%02X%02X%02X",
                    px, py, abgr & 0xFF, (abgr >>> 8) & 0xFF, (abgr >>> 16) & 0xFF, (abgr >>> 24) & 0xFF));
        }
        out.add("samplePixels", samples);
        return out;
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

    private static void disconnectAndStop(Minecraft mc) {
        if (mc.level != null) {
            mc.level.disconnect();
        }
        mc.clearLevel(new GenericDirtMessageScreen(Component.literal("Saving verifier world")));
        mc.setScreen(new TitleScreen());
        mc.stop();
    }
}
