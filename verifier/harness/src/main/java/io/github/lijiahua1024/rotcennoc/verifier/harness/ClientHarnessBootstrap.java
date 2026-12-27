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
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.client.sounds.SoundEngine;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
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
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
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
    private static final String VERIFIER_WORLD = "rotcennoc_client_verifier_world";

    private static volatile boolean initialized = false;
    private static boolean finished = false;

    // Probe phase state
    private static boolean probeTitleReady = false;
    private static int probeTitleWaitTicks = 0;
    private static boolean probeWorldCreateIssued = false;
    private static boolean probeWorldEntered = false;
    private static int probeWorldTicks = 0;
    private static JsonObject probeReport;

    // Main scenario execution state machine
    private enum MainState {
        WAIT_TITLE,
        WAIT_WORLD_ENTER,
        SETTLE_WORLD,
        RUN_SCENARIOS,
        DONE
    }

    private static MainState mainState = MainState.WAIT_TITLE;
    private static int mainWaitTicks = 0;
    private static List<String> requestedScenarios = List.of();
    private static int currentScenarioIdx = 0;
    private static ClientScenarios.ScenarioTask activeTask = null;
    private static ClientScenarioContext activeCtx = null;
    private static long activeScenarioStartNano = 0L;
    private static long allScenariosStartEpoch = 0L;
    private static long allScenariosStartNano = 0L;
    private static JsonObject perScenarioMs = new JsonObject();
    private static ClientDaemonServer activeDaemon = null;

    private ClientHarnessBootstrap() {
    }

    public static void init() {
        if (initialized) {
            return;
        }
        initialized = true;
        ClientVerifierNetwork.init();
        ClientScenarios.registerModBusListeners(FMLJavaModLoadingContext.get().getModEventBus());
        MinecraftForge.EVENT_BUS.addListener(ClientHarnessBootstrap::onClientTick);
        LOGGER.info("ClientHarnessBootstrap registered (phase={})",
                System.getProperty("rotcennoc.verifier.client.phase", "main"));
    }

    private static void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END || finished) {
            return;
        }
        String phase = System.getProperty("rotcennoc.verifier.client.phase", "main");
        if ("probe".equals(phase)) {
            tickProbe();
        } else if ("main".equals(phase)) {
            tickMain(false);
        } else if ("daemon".equals(phase)) {
            tickMain(true);
        }
    }

    // =========================================================================
    // Main & Daemon phases: boot into stabilized flat world, then run scenarios or serve RPCs
    // =========================================================================
    private static void tickMain(boolean daemonMode) {
        Minecraft mc = Minecraft.getInstance();
        Path outDir = Path.of(System.getProperty("rotcennoc.verifier.client.out"));
        String side = System.getProperty("rotcennoc.verifier.client.side", "forge-client");
        long seed = Long.parseLong(System.getProperty("rotcennoc.verifier.client.seed", "20261226"));

        try {
            if (activeDaemon != null) {
                activeDaemon.checkIdleTimeout();
                activeDaemon.tickOnClientThread(mc);
                return;
            }
            switch (mainState) {
                case WAIT_TITLE -> {
                    if (mc.getOverlay() == null && mc.screen instanceof TitleScreen) {
                        mainWaitTicks++;
                        if (mainWaitTicks >= 2) {
                            Files.createDirectories(outDir);
                            String csv = System.getProperty("rotcennoc.verifier.client.scenarios", "all");
                            requestedScenarios = "all".equalsIgnoreCase(csv.strip())
                                    ? ClientScenarios.ALL
                                    : Arrays.stream(csv.split(",")).map(String::strip)
                                            .filter(s -> !s.isEmpty()).toList();
                            mainState = MainState.WAIT_WORLD_ENTER;
                            mainWaitTicks = 0;
                            launchFlatWorld(mc, VERIFIER_WORLD, seed);
                        }
                    }
                }
                case WAIT_WORLD_ENTER -> {
                    if (mc.level != null && mc.player != null && mc.getConnection() != null && mc.screen == null) {
                        ClientScenarios.stabilizeWorldAndPlayer(mc);
                        mainState = MainState.SETTLE_WORLD;
                        mainWaitTicks = 0;
                    }
                }
                case SETTLE_WORLD -> {
                    mainWaitTicks++;
                    if (mainWaitTicks >= 10) {
                        ClientScenarios.stabilizeWorldAndPlayer(mc);
                        if (daemonMode) {
                            int port = Integer.parseInt(System.getProperty("rotcennoc.verifier.client.daemon.port", "0"));
                            String token = System.getProperty("rotcennoc.verifier.client.daemon.token", "local");
                            Path readyFile = Path.of(System.getProperty("rotcennoc.verifier.client.daemon.readyFile",
                                    outDir.resolve("ready.json").toString()));
                            long idleSec = Long.parseLong(System.getProperty("rotcennoc.verifier.client.daemon.idleTimeoutSec", "600"));
                            String cliJar = System.getProperty("rotcennoc.verifier.client.daemon.forgeClientJar", "");
                            String uniJar = System.getProperty("rotcennoc.verifier.client.daemon.forgeUniversalJar", "");
                            String userdevJar = System.getProperty("rotcennoc.verifier.client.daemon.userdevJar", "");
                            ClientDaemonServer daemon = new ClientDaemonServer(
                                    VERIFIER_WORLD, token, readyFile, idleSec, cliJar, uniJar, userdevJar,
                                    () -> {
                                        finished = true;
                                        disconnectAndStop(mc);
                                    });
                            daemon.start(port);
                            activeDaemon = daemon;
                            return;
                        }
                        allScenariosStartEpoch = System.currentTimeMillis();
                        allScenariosStartNano = System.nanoTime();
                        currentScenarioIdx = 0;
                        perScenarioMs = new JsonObject();
                        mainState = MainState.RUN_SCENARIOS;
                    }
                }
                case RUN_SCENARIOS -> {
                    if (currentScenarioIdx >= requestedScenarios.size()) {
                        writeMainTimings(outDir);
                        mainState = MainState.DONE;
                        finished = true;
                        TraceLogAppender.unbind();
                        disconnectAndStop(mc);
                        return;
                    }
                    String scenName = requestedScenarios.get(currentScenarioIdx);
                    if (activeTask == null) {
                        activeScenarioStartNano = System.nanoTime();
                        activeCtx = ClientScenarioContext.openTrace(mc, outDir, scenName, seed, side);
                        activeTask = ClientScenarios.createTask(scenName, VERIFIER_WORLD);
                        TraceLogAppender.bind(activeCtx);
                    }
                    boolean done;
                    try {
                        done = activeTask.tick(mc, activeCtx);
                    } catch (Throwable t) {
                        LOGGER.error("Client scenario {} crashed", scenName, t);
                        try {
                            activeTask.cleanup(mc);
                        } catch (Throwable ignored) {
                        }
                        TraceLogAppender.unbind();
                        try {
                            activeCtx.crash(t);
                            activeCtx.close();
                        } catch (Throwable ignored) {
                        }
                        double ms = (System.nanoTime() - activeScenarioStartNano) / 1_000_000.0;
                        perScenarioMs.addProperty(scenName, ms);
                        activeTask = null;
                        activeCtx = null;
                        currentScenarioIdx++;
                        return;
                    }

                    if (done) {
                        try {
                            activeTask.cleanup(mc);
                        } catch (Throwable ignored) {
                        }
                        TraceLogAppender.unbind();
                        activeCtx.complete();
                        activeCtx.close();
                        double ms = (System.nanoTime() - activeScenarioStartNano) / 1_000_000.0;
                        perScenarioMs.addProperty(scenName, ms);
                        activeTask = null;
                        activeCtx = null;
                        currentScenarioIdx++;
                    }
                }
                case DONE -> {
                }
            }
        } catch (Throwable t) {
            finished = true;
            LOGGER.error("Client verifier harness top-level failure", t);
            TraceLogAppender.unbind();
            if (activeTask != null) {
                try {
                    activeTask.cleanup(mc);
                } catch (Throwable ignored) {
                }
            }
            if (activeCtx != null) {
                try {
                    activeCtx.crash(t);
                    activeCtx.close();
                } catch (Throwable ignored) {
                }
            }
            disconnectAndStop(mc);
        }
    }

    private static void writeMainTimings(Path outDir) throws Exception {
        long endEpoch = System.currentTimeMillis();
        double totalMs = (System.nanoTime() - allScenariosStartNano) / 1_000_000.0;
        JsonObject timings = new JsonObject();
        timings.addProperty("phase", "main");
        timings.addProperty("scenarioCount", requestedScenarios.size());
        timings.addProperty("scenariosStartEpochMs", allScenariosStartEpoch);
        timings.addProperty("scenariosEndEpochMs", endEpoch);
        timings.addProperty("totalScenariosMs", totalMs);
        timings.add("scenariosMs", perScenarioMs);
        Files.writeString(outDir.resolve("client-timings-main.json"),
                new GsonBuilder().setPrettyPrinting().create().toJson(timings), StandardCharsets.UTF_8);
    }

    // =========================================================================
    // Probe phase: Stage 1 environment / agent / renderer verification
    // =========================================================================
    private static void tickProbe() {
        Minecraft mc = Minecraft.getInstance();
        Path outDir = Path.of(System.getProperty("rotcennoc.verifier.client.out"));
        long seed = Long.parseLong(System.getProperty("rotcennoc.verifier.client.seed", "20261226"));

        try {
            if (!probeTitleReady) {
                if (mc.getOverlay() == null && mc.screen instanceof TitleScreen) {
                    probeTitleWaitTicks++;
                    if (probeTitleWaitTicks >= 2) {
                        probeTitleReady = true;
                        probeReport = new JsonObject();
                        Files.createDirectories(outDir);
                        runTitlePhaseProbes(mc, outDir, probeReport);
                        probeWorldCreateIssued = true;
                        launchFlatWorld(mc, PROBE_WORLD, seed);
                    }
                }
                return;
            }

            if (probeWorldCreateIssued && mc.level != null && mc.player != null) {
                if (!probeWorldEntered) {
                    probeWorldEntered = true;
                    ClientScenarios.stabilizeWorldAndPlayer(mc);
                }
                probeWorldTicks++;
                if (probeWorldTicks >= 20) {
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

        JsonObject render1 = renderTooltipOffscreen(mc, outDir.resolve("probe-tooltip-1.png"));
        JsonObject render2 = renderTooltipOffscreen(mc, outDir.resolve("probe-tooltip-2.png"));
        boolean det = render1.get("sha256").getAsString().equals(render2.get("sha256").getAsString())
                && render1.get("distinctColors").getAsInt() >= 3;
        report.addProperty("offscreenRenderDeterministic", det);
        report.add("offscreenRender1", render1);
        report.add("offscreenRender2", render2);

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
                return summarizeProbeImage(img);
            }
        } finally {
            target.destroyBuffers();
            mc.getMainRenderTarget().bindWrite(true);
        }
    }

    private static void captureWorldProbe(Minecraft mc, Path outDir, JsonObject report) throws Exception {
        try (NativeImage img = Screenshot.takeScreenshot(mc.getMainRenderTarget())) {
            img.writeToFile(outDir.resolve("probe-world.png"));
            JsonObject summary = summarizeProbeImage(img);
            report.add("worldRender", summary);
            report.addProperty("worldRenderNonBlank", summary.get("distinctColors").getAsInt() >= 2);
            report.addProperty("worldTicks", probeWorldTicks);
            report.addProperty("playerY", mc.player != null ? mc.player.getY() : -999.0);
        }
    }

    private static JsonObject summarizeProbeImage(NativeImage img) throws Exception {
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

    static void launchFlatWorld(Minecraft mc, String worldName, long seed) {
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
