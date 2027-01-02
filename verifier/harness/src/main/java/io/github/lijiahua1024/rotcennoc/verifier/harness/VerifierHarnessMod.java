package io.github.lijiahua1024.rotcennoc.verifier.harness;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestBlockEntity;
import io.github.lijiahua1024.rotcennoc.testmod.TestCounterCapability;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import net.minecraft.commands.Commands;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayerGameMode;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.inventory.AnvilMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.loading.FMLEnvironment;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * In-game Forge mod that executes verifier scenarios deterministically and writes TraceWriter JSONL files.
 *
 * Activated when system property {@code rotcennoc.verifier.out} is set.
 * Properties:
 *   -Drotcennoc.verifier.out=<trace-dir>
 *   -Drotcennoc.verifier.side=<side-name>            (default: forge-server)
 *   -Drotcennoc.verifier.seed=<long>                (default: 20261226)
 *   -Drotcennoc.verifier.phase=<main|reload>        (default: main)
 *   -Drotcennoc.verifier.scenarios=<csv|all>        (default: all)
 */
@Mod(VerifierHarnessMod.MOD_ID)
public final class VerifierHarnessMod {
    public static final String MOD_ID = "rotcennoc_verifier";
    private static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);
    private static final int TRIGGER_TICK = 5;
    private static final long RELOAD_TICK_OFFSET = 100L;

    private boolean chunksForced;
    private boolean executed;
    private int ticks;
    private DaemonServer activeDaemon;
    private boolean judgeChecked;
    private JudgeMode judge;

    public VerifierHarnessMod() {
        TraceLogAppender.install();
        MinecraftForge.EVENT_BUS.addListener(this::onServerTick);
        if (FMLEnvironment.dist == Dist.CLIENT) {
            String clientOut = System.getProperty("rotcennoc.verifier.client.out");
            if (clientOut != null && !clientOut.isBlank()) {
                ClientHarnessBootstrap.init();
            }
        }
    }

    private void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END) {
            return;
        }
        if (activeDaemon != null) {
            activeDaemon.checkIdleTimeout();
            return;
        }
        if (executed) {
            return;
        }
        if (!judgeChecked) {
            judgeChecked = true;
            judge = JudgeMode.detect(event.getServer());
        }
        if (judge != null) {
            judge.tick(event.getServer());
            return;
        }
        String outProp = System.getProperty("rotcennoc.verifier.out");
        if (outProp == null || outProp.isBlank()) {
            return;
        }
        ticks++;
        if (!chunksForced && ticks == 2) {
            chunksForced = true;
            ServerLevel overworld = event.getServer().overworld();
            String phase = System.getProperty("rotcennoc.verifier.phase", "main");
            List<String> requested = resolveRequestedScenarios();
            boolean needLegacy = "daemon".equals(phase) || "probe".equals(phase)
                    || requested.stream().anyMatch(n -> !QuestionScenarioRegistry.contains(n));
            if (needLegacy) {
                Scenarios.forceLoadArenaChunks(overworld);
            }
            if ("daemon".equals(phase)) {
                QuestionArena.ensureArenaLoaded(overworld, List.of(QuestionArena.ORIGIN));
            }
            for (String name : requested) {
                QuestionScenario qs = QuestionScenarioRegistry.get(name);
                if (qs != null) {
                    QuestionArena.ensureArenaLoaded(overworld, qs.arenaPositions());
                }
            }
            return;
        }
        if (ticks < TRIGGER_TICK) {
            return;
        }
        executed = true;

        MinecraftServer server = event.getServer();
        ServerLevel level = server.overworld();
        stabilizeWorld(server, level);

        Path outDir = Path.of(outProp);
        String side = System.getProperty("rotcennoc.verifier.side", "forge-server");
        long seed = Long.parseLong(System.getProperty("rotcennoc.verifier.seed", "20261226"));
        String phase = System.getProperty("rotcennoc.verifier.phase", "main");
        List<String> requested = resolveRequestedScenarios();

        if ("daemon".equals(phase)) {
            try {
                int port = Integer.parseInt(System.getProperty("rotcennoc.verifier.daemon.port", "0"));
                String token = System.getProperty("rotcennoc.verifier.daemon.token", "local");
                Path readyFile = Path.of(System.getProperty("rotcennoc.verifier.daemon.readyFile",
                        outDir.resolve("ready.json").toString()));
                long idleSec = Long.parseLong(System.getProperty("rotcennoc.verifier.daemon.idleTimeoutSec", "600"));
                String srvJar = System.getProperty("rotcennoc.verifier.daemon.forgeServerJar", "");
                String uniJar = System.getProperty("rotcennoc.verifier.daemon.forgeUniversalJar", "");
                String userdevJar = System.getProperty("rotcennoc.verifier.daemon.userdevJar", "");
                DaemonServer daemon = new DaemonServer(server, level, token, readyFile, idleSec, srvJar, uniJar, userdevJar);
                daemon.start(port);
                this.activeDaemon = daemon;
            } catch (Throwable t) {
                LOGGER.error("Failed to start verifier daemon", t);
                server.halt(false);
            }
            return;
        }

        JsonObject timings = new JsonObject();
        timings.addProperty("phase", phase);
        timings.addProperty("scenarioCount", requested.size());
        JsonObject perScenarioMs = new JsonObject();

        try {
            Files.createDirectories(outDir);
            if ("probe".equals(phase)) {
                runAgentProbe(server, level, outDir, seed);
                return;
            }
            long scenariosStartEpoch = System.currentTimeMillis();
            long scenariosStartNano = System.nanoTime();
            timings.addProperty("scenariosStartEpochMs", scenariosStartEpoch);
            if ("reload".equals(phase)) {
                for (String name : requested) {
                    if (!"s09_block_entity_save_reload".equals(name)) {
                        continue;
                    }
                    long t0 = System.nanoTime();
                    runReloadScenario(server, level, outDir, name, seed, side);
                    perScenarioMs.addProperty(name, (System.nanoTime() - t0) / 1_000_000.0);
                }
            } else {
                for (String name : requested) {
                    long t0 = System.nanoTime();
                    if ("s09_block_entity_save_reload".equals(name)) {
                        runSaveStageScenario(server, level, outDir, name, seed, side);
                    } else {
                        runSingleScenario(server, level, outDir, name, seed, side);
                    }
                    perScenarioMs.addProperty(name, (System.nanoTime() - t0) / 1_000_000.0);
                }
            }
            long scenariosEndEpoch = System.currentTimeMillis();
            double totalScenariosMs = (System.nanoTime() - scenariosStartNano) / 1_000_000.0;
            timings.addProperty("scenariosEndEpochMs", scenariosEndEpoch);
            timings.addProperty("totalScenariosMs", totalScenariosMs);
            timings.add("scenariosMs", perScenarioMs);
            Path timingFile = outDir.resolve("timings-" + phase + ".json");
            Files.writeString(timingFile,
                    new GsonBuilder().setPrettyPrinting().create().toJson(timings), StandardCharsets.UTF_8);
        } catch (Throwable t) {
            LOGGER.error("Verifier harness top-level failure", t);
        } finally {
            TraceLogAppender.unbind();
            server.halt(false);
        }
    }

    /**
     * Step-1 diagnostic probe: validates ModLauncher ClassTransformer access, transform parity on
     * all 10 scenario target classes, JVMTI redefine/restore/readback, CoverageRuntime probes,
     * and s09 true chunk unload + disk reload without restarting the JVM.
     */
    @SuppressWarnings("unchecked")
    private static void runAgentProbe(MinecraftServer server, ServerLevel level, Path outDir, long seed)
            throws Exception {
        JsonObject report = new JsonObject();
        ClassLoader sysCl = ClassLoader.getSystemClassLoader();
        Class<?> agentCls = Class.forName("io.github.lijiahua1024.rotcennoc.verifier.agent.VerifierAgent", false, sysCl);
        Class<?> bcCls = Class.forName("io.github.lijiahua1024.rotcennoc.verifier.agent.BytecodeUtils", false, sysCl);
        Class<?> covCls = Class.forName("io.github.lijiahua1024.rotcennoc.verifier.agent.boot.CoverageRuntime", false, sysCl);

        // Touch all 10 target classes so they are guaranteed loaded
        Class<?>[] targets = new Class<?>[]{
                LivingEntity.class,
                ServerPlayerGameMode.class,
                ItemStack.class,
                Explosion.class,
                Commands.class,
                AnvilMenu.class,
                ServerGamePacketListenerImpl.class,
                FriendlyByteBuf.class,
                BlockEntity.class,
                CropBlock.class
        };

        Method inspectM = agentCls.getMethod("initAndInspectModLauncher", Class.class);
        Map<String, Object> mlInfo = (Map<String, Object>) inspectM.invoke(null, LivingEntity.class);
        report.add("modLauncher", new GsonBuilder().create().toJsonTree(mlInfo));

        // 1. Check ModLauncher ClassTransformer parity against startup-captured original bytes
        String forgeJarPath = System.getProperty("rotcennoc.verifier.probe.forgeJar", "");
        JsonObject transformParity = new JsonObject();
        if (!forgeJarPath.isBlank() && Files.exists(Path.of(forgeJarPath))) {
            Method transformM = agentCls.getMethod("transformWithForge", String.class, byte[].class);
            Method getOrigM = agentCls.getMethod("getOriginalBytes", String.class);
            Method digestM = bcCls.getMethod("classBehaviorDigest", byte[].class);
            try (ZipFile zf = new ZipFile(forgeJarPath)) {
                for (Class<?> tc : targets) {
                    String internal = tc.getName().replace('.', '/');
                    JsonObject entry = new JsonObject();
                    ZipEntry ze = zf.getEntry(internal + ".class");
                    byte[] origBytes = (byte[]) getOrigM.invoke(null, internal);
                    entry.addProperty("origCaptured", origBytes != null);
                    if (ze != null && origBytes != null) {
                        byte[] raw;
                        try (InputStream is = zf.getInputStream(ze)) {
                            raw = is.readAllBytes();
                        }
                        byte[] transformed = (byte[]) transformM.invoke(null, internal, raw);
                        String origDigest = (String) digestM.invoke(null, (Object) origBytes);
                        String transDigest = (String) digestM.invoke(null, (Object) transformed);
                        String rawDigest = (String) digestM.invoke(null, (Object) raw);
                        entry.addProperty("rawMatchesOrig", rawDigest.equals(origDigest));
                        entry.addProperty("transformedMatchesOrig", transDigest.equals(origDigest));
                        entry.addProperty("exactByteMatch", Arrays.equals(origBytes, transformed));
                        entry.addProperty("rawLen", raw.length);
                        entry.addProperty("origLen", origBytes.length);
                        entry.addProperty("transformedLen", transformed.length);
                    }
                    transformParity.add(internal, entry);
                }
            }
        }
        report.add("transformParity", transformParity);

        // 2. Test redefine + restore + JVMTI readback on LivingEntity & ItemStack
        JsonObject redefineProbe = new JsonObject();
        Method redefineM = agentCls.getMethod("redefine", Map.class);
        Method restoreM = agentCls.getMethod("restoreOriginals", List.class);
        Method verifyM = agentCls.getMethod("verifyRestoredBytecode", List.class);
        Method getOrigM = agentCls.getMethod("getOriginalBytes", String.class);
        for (String internal : List.of("net/minecraft/world/entity/LivingEntity", "net/minecraft/world/item/ItemStack")) {
            JsonObject rp = new JsonObject();
            try {
                byte[] orig = (byte[]) getOrigM.invoke(null, internal);
                Map<String, byte[]> map = new LinkedHashMap<>();
                map.put(internal, orig);
                redefineM.invoke(null, map);
                restoreM.invoke(null, List.of(internal));
                List<String> mismatches = (List<String>) verifyM.invoke(null, List.of(internal));
                rp.addProperty("ok", mismatches.isEmpty());
                rp.add("mismatches", new GsonBuilder().create().toJsonTree(mismatches));
            } catch (Throwable t) {
                rp.addProperty("ok", false);
                rp.addProperty("error", t.toString() + (t.getCause() != null ? " / " + t.getCause() : ""));
            }
            redefineProbe.add(internal, rp);
        }
        report.add("redefineProbe", redefineProbe);

        // 3. Test CoverageRuntime instrumentation on LivingEntity + CropBlock while running s01 & s10
        JsonObject covProbe = new JsonObject();
        try {
            Method enableCovM = agentCls.getMethod("enableCoverageInstrumentation", Set.class);
            Method disableCovM = agentCls.getMethod("disableCoverageInstrumentation", List.class);
            Method beginM = covCls.getMethod("beginRecording");
            Method endM = covCls.getMethod("endRecordingAndSnapshot");

            Set<String> covSet = Set.of(
                    "net/minecraft/world/entity/LivingEntity",
                    "net/minecraft/world/level/block/CropBlock"
            );
            List<String> instrumented = (List<String>) enableCovM.invoke(null, covSet);
            covProbe.addProperty("instrumentedCount", instrumented.size());

            beginM.invoke(null);
            Path tmpTrace = outDir.resolve("probe-s01.jsonl");
            try (ScenarioContext ctx = ScenarioContext.openTrace(server, tmpTrace, "s01_living_hurt", seed, "probe")) {
                Scenarios.runMain("s01_living_hurt", server, level, ctx, seed);
                ctx.complete();
            }
            List<String> hitS01 = (List<String>) endM.invoke(null);
            Files.deleteIfExists(tmpTrace);

            disableCovM.invoke(null, instrumented);
            List<String> postCovMismatches = (List<String>) verifyM.invoke(null, instrumented);

            covProbe.addProperty("hitCountS01", hitS01.size());
            covProbe.addProperty("s01HitLivingHurt",
                    hitS01.stream().anyMatch(k -> k.startsWith("net/minecraft/world/entity/LivingEntity#m_6475_(")));
            covProbe.addProperty("s01HitCropRandomTick",
                    hitS01.stream().anyMatch(k -> k.startsWith("net/minecraft/world/level/block/CropBlock#m_213898_(")));
            covProbe.addProperty("restoreVerified", postCovMismatches.isEmpty());
            JsonArray sampleHits = new JsonArray();
            hitS01.stream().limit(15).forEach(sampleHits::add);
            covProbe.add("sampleHits", sampleHits);
        } catch (Throwable t) {
            covProbe.addProperty("error", t.toString() + (t.getCause() != null ? " / " + t.getCause() : ""));
        }
        report.add("coverageProbe", covProbe);

        // 4. Test s09 true chunk unload + disk reload without restarting JVM
        JsonObject s09Probe = new JsonObject();
        try {
            level.setBlock(Scenarios.S09_BE_POS, TestMod.TEST_ENTITY_BLOCK.get().defaultBlockState(), 3);
            BlockEntity beforeBe = level.getBlockEntity(Scenarios.S09_BE_POS);
            if (beforeBe instanceof TestBlockEntity tbe) {
                tbe.setVanillaVal(123);
                tbe.getPersistentData().putString("verifier_note", "persisted_across_restart");
                tbe.getPersistentData().putInt("verifier_num", 456);
                tbe.getCapability(TestCounterCapability.CAPABILITY).ifPresent(c -> c.setValue(77));
                tbe.setChanged();
            }
            boolean saved = server.saveEverything(true, true, true);
            s09Probe.addProperty("saved", saved);

            WorldResetter.UnloadStats unload = WorldResetter.unloadAndReloadS09Chunk(server, level, beforeBe);
            s09Probe.addProperty("unloaded", unload.evicted());
            s09Probe.addProperty("unloadTicks", unload.ticks());
            s09Probe.addProperty("unloadMs", unload.elapsedMs());
            s09Probe.addProperty("chunkNowNullAtEnd", unload.chunkNowWasNull());
            s09Probe.addProperty("beforeBeRemoved", beforeBe != null && beforeBe.isRemoved());
            s09Probe.addProperty("newInstance", unload.newInstance());
            s09Probe.addProperty("levelNoSave", level.noSave());
            s09Probe.addProperty("forcedChunksCount", level.getForcedChunks().size());
            s09Probe.addProperty("s09InForcedChunks",
                    level.getForcedChunks().contains(net.minecraft.world.level.ChunkPos.asLong(
                            Scenarios.S09_BE_POS.getX() >> 4, Scenarios.S09_BE_POS.getZ() >> 4)));
            try {
                Method inspM = agentCls.getMethod("inspectFields", Object.class, Set.class);
                Map<String, String> cmFields = (Map<String, String>) inspM.invoke(
                        null, level.getChunkSource().chunkMap, Set.of());
                s09Probe.add("chunkMapFields", new GsonBuilder().create().toJsonTree(cmFields));
            } catch (Throwable t) {
                s09Probe.addProperty("chunkMapInspectErr", t.toString());
            }
            if (unload.reloadedBlockEntity() instanceof TestBlockEntity tbe) {
                s09Probe.addProperty("reloadedVanillaVal", tbe.getVanillaVal());
                s09Probe.addProperty("reloadedNote", tbe.getPersistentData().getString("verifier_note"));
                s09Probe.addProperty("reloadedCapCounter", tbe.getCapability(TestCounterCapability.CAPABILITY)
                        .map(TestCounterCapability.ITestCounter::getValue).orElse(-1));
            }
            level.setBlock(Scenarios.S09_BE_POS, Blocks.AIR.defaultBlockState(), 3);
        } catch (Throwable t) {
            s09Probe.addProperty("error", t.toString());
        }
        report.add("s09UnloadProbe", s09Probe);

        Files.writeString(outDir.resolve("probe-report.json"),
                new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create().toJson(report),
                StandardCharsets.UTF_8);
    }

    private static List<String> resolveRequestedScenarios() {
        String scenProp = System.getProperty("rotcennoc.verifier.scenarios", "all");
        if ("all".equalsIgnoreCase(scenProp)) {
            return Scenarios.ALL;
        }
        if ("questions".equalsIgnoreCase(scenProp)) {
            return QuestionScenarioRegistry.allIds();
        }
        return Arrays.stream(scenProp.split(",")).map(String::strip).filter(s -> !s.isEmpty()).toList();
    }

    static void stabilizeWorld(MinecraftServer server, ServerLevel level) {
        GameRules rules = server.getGameRules();
        rules.getRule(GameRules.RULE_DOMOBSPAWNING).set(false, server);
        rules.getRule(GameRules.RULE_DAYLIGHT).set(false, server);
        rules.getRule(GameRules.RULE_WEATHER_CYCLE).set(false, server);
        rules.getRule(GameRules.RULE_RANDOMTICKING).set(0, server);
        level.setDayTime(6000L);
    }

    private static void runSingleScenario(MinecraftServer server, ServerLevel level, Path outDir,
                                          String name, long seed, String side) throws IOException {
        if (QuestionScenarioRegistry.contains(name)) {
            stabilizeWorld(server, level);
            level.random.setSeed(seed);
        }
        Path traceFile = outDir.resolve(name + ".jsonl");
        LOGGER.info("[verifier-scenario-begin] {}", name);
        try (ScenarioContext ctx = ScenarioContext.openTrace(server, traceFile, name, seed, side)) {
            TraceLogAppender.bind(ctx);
            try {
                Scenarios.runMain(name, server, level, ctx, seed);
                ctx.complete();
            } catch (Throwable t) {
                LOGGER.error("Scenario {} crashed", name, t);
                ctx.crash(t);
            } finally {
                TraceLogAppender.unbind();
            }
        } finally {
            LOGGER.info("[verifier-scenario-end] {}", name);
        }
    }

    private static void runSaveStageScenario(MinecraftServer server, ServerLevel level, Path outDir,
                                             String name, long seed, String side) throws IOException {
        Path stageFile = outDir.resolve(name + ".phase1.stage");
        Path traceFile = outDir.resolve(name + ".jsonl");
        LOGGER.info("[verifier-scenario-begin] {}", name);
        try (ScenarioContext ctx = ScenarioContext.openStage(server, stageFile)) {
            TraceLogAppender.bind(ctx);
            try {
                Scenarios.runMain(name, server, level, ctx, seed);
            } catch (Throwable t) {
                LOGGER.error("Scenario {} save phase crashed", name, t);
                TraceLogAppender.unbind();
                try (ScenarioContext crashCtx = ScenarioContext.openReloadTrace(
                        server, stageFile, traceFile, name, seed, side, RELOAD_TICK_OFFSET)) {
                    crashCtx.crash(t);
                }
            } finally {
                TraceLogAppender.unbind();
            }
        } finally {
            LOGGER.info("[verifier-scenario-end] {}", name);
        }
    }

    private static void runReloadScenario(MinecraftServer server, ServerLevel level, Path outDir,
                                          String name, long seed, String side) throws IOException {
        Path stageFile = outDir.resolve(name + ".phase1.stage");
        Path traceFile = outDir.resolve(name + ".jsonl");
        if (Files.exists(traceFile)) {
            // Save phase already crashed and wrote crash trace; do not overwrite it.
            return;
        }
        LOGGER.info("[verifier-scenario-begin] {}", name);
        try (ScenarioContext ctx = ScenarioContext.openReloadTrace(
                server, stageFile, traceFile, name, seed, side, RELOAD_TICK_OFFSET)) {
            TraceLogAppender.bind(ctx);
            try {
                Scenarios.runReload(name, server, level, ctx);
                ctx.complete();
            } catch (Throwable t) {
                LOGGER.error("Scenario {} reload phase crashed", name, t);
                ctx.crash(t);
            } finally {
                TraceLogAppender.unbind();
            }
        } finally {
            LOGGER.info("[verifier-scenario-end] {}", name);
            Files.deleteIfExists(stageFile);
        }
    }
}
