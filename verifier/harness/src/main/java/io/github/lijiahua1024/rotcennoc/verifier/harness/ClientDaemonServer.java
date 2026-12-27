package io.github.lijiahua1024.rotcennoc.verifier.harness;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.client.Minecraft;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.lang.reflect.Method;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Resident loopback JSON-line TCP server running inside a Forge 47.4.32 client JVM.
 *
 * Uses the exact same RPC protocol as {@link DaemonServer} ({@code ping}, {@code gc_memory},
 * {@code profile_coverage}, {@code run_clean}, {@code swap_and_run}, {@code shutdown}), while
 * driving single-tick and multi-tick client scenarios (including async resource-pack reloads and
 * world exit/re-enter) cleanly on the Minecraft client tick loop.
 */
public final class ClientDaemonServer {
    private static final Logger LOGGER = LoggerFactory.getLogger("rotcennoc_client_daemon");
    private static final Gson COMPACT_GSON = new GsonBuilder().disableHtmlEscaping().create();
    private static final Gson PRETTY_GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    private final String worldName;
    private final String token;
    private final Path readyFile;
    private final long idleTimeoutMs;
    private final String forgeClientJarPath;
    private final String forgeUniversalJarPath;
    private final String userdevJarPath;
    private final Runnable onShutdownClient;

    private final AtomicBoolean running = new AtomicBoolean(false);
    private final AtomicBoolean poisoned = new AtomicBoolean(false);
    private final AtomicBoolean shutdownRequested = new AtomicBoolean(false);
    private final AtomicInteger swapCount = new AtomicInteger(0);
    private final AtomicLong lastActivityMs = new AtomicLong(System.currentTimeMillis());

    private ServerSocket serverSocket;
    private volatile String poisonReason = "";

    // Coverage maps populated by profile_coverage
    private volatile boolean coverageProfiled = false;
    private volatile Map<String, Set<String>> coverageByScenario = Map.of();
    private volatile Map<String, List<String>> scenariosByMethod = Map.of();
    private volatile Map<String, List<String>> scenariosByClass = Map.of();

    // Command queue & active multi-tick job (accessed exclusively on client thread except offer)
    private record PendingRequest(String cmd, JsonObject req, CompletableFuture<JsonObject> future) {
    }

    private final Queue<PendingRequest> pendingQueue = new ConcurrentLinkedQueue<>();
    private ActiveJob activeJob = null;

    // Reflection handles to VerifierAgent, BytecodeUtils, and CoverageRuntime
    private final Class<?> agentCls;
    private final Class<?> bcCls;
    private final Class<?> covCls;
    private final Method mTransformWithForge;
    private final Method mGetOriginalBytes;
    private final Method mFindLoadedClass;
    private final Method mRedefine;
    private final Method mRestoreOriginals;
    private final Method mVerifyRestoredBytecode;
    private final Method mEnableCoverage;
    private final Method mDisableCoverage;
    private final Method mMemoryStats;
    private final Method mClassBehaviorDigest;
    private final Method mAnalyzeAndSplice;
    private final Method mReferencedInnerClasses;
    private final Method mMethodDigests;
    private final Method mBeginRecording;
    private final Method mEndRecording;

    public ClientDaemonServer(String worldName, String token, Path readyFile, long idleTimeoutSec,
                              String forgeClientJarPath, String forgeUniversalJarPath, String userdevJarPath,
                              Runnable onShutdownClient) throws Exception {
        this.worldName = worldName;
        this.token = token;
        this.readyFile = readyFile;
        this.idleTimeoutMs = Math.max(10L, idleTimeoutSec) * 1000L;
        this.forgeClientJarPath = forgeClientJarPath;
        this.forgeUniversalJarPath = forgeUniversalJarPath;
        this.userdevJarPath = userdevJarPath;
        this.onShutdownClient = onShutdownClient;

        ClassLoader sysCl = ClassLoader.getSystemClassLoader();
        this.agentCls = Class.forName("io.github.lijiahua1024.rotcennoc.verifier.agent.VerifierAgent", false, sysCl);
        this.bcCls = Class.forName("io.github.lijiahua1024.rotcennoc.verifier.agent.BytecodeUtils", false, sysCl);
        this.covCls = Class.forName("io.github.lijiahua1024.rotcennoc.verifier.agent.boot.CoverageRuntime", false, sysCl);

        this.mTransformWithForge = agentCls.getMethod("transformWithForge", String.class, byte[].class);
        this.mGetOriginalBytes = agentCls.getMethod("getOriginalBytes", String.class);
        this.mFindLoadedClass = agentCls.getMethod("findLoadedClass", String.class);
        this.mRedefine = agentCls.getMethod("redefine", Map.class);
        this.mRestoreOriginals = agentCls.getMethod("restoreOriginals", List.class);
        this.mVerifyRestoredBytecode = agentCls.getMethod("verifyRestoredBytecode", List.class);
        this.mEnableCoverage = agentCls.getMethod("enableCoverageInstrumentation", Set.class);
        this.mDisableCoverage = agentCls.getMethod("disableCoverageInstrumentation", List.class);
        this.mMemoryStats = agentCls.getMethod("memoryStats", boolean.class);
        this.mClassBehaviorDigest = bcCls.getMethod("classBehaviorDigest", byte[].class);
        this.mAnalyzeAndSplice = bcCls.getMethod("analyzeAndSplice",
                byte[].class, byte[].class, byte[].class, ClassLoader.class, Map.class, Map.class);
        this.mReferencedInnerClasses = bcCls.getMethod("referencedInnerClasses", byte[].class);
        this.mMethodDigests = bcCls.getMethod("methodDigests", byte[].class);
        this.mBeginRecording = covCls.getMethod("beginRecording");
        this.mEndRecording = covCls.getMethod("endRecordingAndSnapshot");
    }

    public void start(int requestedPort) throws Exception {
        Method initMl = agentCls.getMethod("initAndInspectModLauncher", Class.class);
        initMl.invoke(null, Minecraft.class);

        serverSocket = new ServerSocket(requestedPort, 16, InetAddress.getByName("127.0.0.1"));
        int boundPort = serverSocket.getLocalPort();
        running.set(true);
        lastActivityMs.set(System.currentTimeMillis());

        Thread acceptor = new Thread(this::acceptLoop, "RotcennocClientVerifierDaemon");
        acceptor.setDaemon(true);
        acceptor.start();

        JsonObject ready = new JsonObject();
        ready.addProperty("port", boundPort);
        ready.addProperty("pid", ProcessHandle.current().pid());
        ready.addProperty("token", token);
        ready.addProperty("startedAtEpochMs", System.currentTimeMillis());
        ready.addProperty("trackedClasses", (int) agentCls.getMethod("trackedClassCount").invoke(null));
        Path tmp = readyFile.resolveSibling(readyFile.getFileName() + ".tmp");
        if (readyFile.getParent() != null) {
            Files.createDirectories(readyFile.getParent());
        }
        Files.writeString(tmp, PRETTY_GSON.toJson(ready), StandardCharsets.UTF_8);
        Files.move(tmp, readyFile, StandardCopyOption.REPLACE_EXISTING);
        LOGGER.info("Client verifier daemon listening on 127.0.0.1:{} (pid={})", boundPort, ProcessHandle.current().pid());
    }

    public void checkIdleTimeout() {
        if (!running.get()) {
            return;
        }
        if (System.currentTimeMillis() - lastActivityMs.get() > idleTimeoutMs) {
            LOGGER.info("Client verifier daemon idle timeout ({} ms) reached; shutting down.", idleTimeoutMs);
            requestShutdown();
        }
    }

    private void requestShutdown() {
        if (running.compareAndSet(true, false)) {
            try {
                if (serverSocket != null) {
                    serverSocket.close();
                }
            } catch (IOException ignored) {
            }
            shutdownRequested.set(true);
        }
    }

    /**
     * Driven on every {@code TickEvent.ClientTickEvent (END)} on the Minecraft client thread.
     */
    public void tickOnClientThread(Minecraft mc) {
        if (shutdownRequested.compareAndSet(true, false)) {
            TraceLogAppender.unbind();
            onShutdownClient.run();
            return;
        }

        if (activeJob != null) {
            lastActivityMs.set(System.currentTimeMillis());
            boolean finished = activeJob.tick(mc);
            if (finished) {
                activeJob = null;
            }
            return;
        }

        PendingRequest next = pendingQueue.poll();
        if (next == null) {
            return;
        }
        lastActivityMs.set(System.currentTimeMillis());
        try {
            switch (next.cmd()) {
                case "ping" -> next.future().complete(handlePing());
                case "gc_memory" -> next.future().complete(handleGcMemory());
                case "profile_coverage" -> {
                    activeJob = startProfileCoverage(next.req(), next.future());
                    if (activeJob != null && activeJob.tick(mc)) {
                        activeJob = null;
                    }
                }
                case "run_clean" -> {
                    activeJob = startRunClean(next.req(), next.future());
                    if (activeJob != null && activeJob.tick(mc)) {
                        activeJob = null;
                    }
                }
                case "swap_and_run" -> {
                    activeJob = startSwapAndRun(next.req(), next.future());
                    if (activeJob != null && activeJob.tick(mc)) {
                        activeJob = null;
                    }
                }
                default -> next.future().complete(errorResp("Unknown command: " + next.cmd(), false));
            }
        } catch (Throwable t) {
            Throwable root = (t instanceof java.lang.reflect.InvocationTargetException ite && ite.getCause() != null)
                    ? ite.getCause() : t;
            LOGGER.error("Client daemon command {} failed", next.cmd(), root);
            next.future().complete(errorResp("CLIENT_ERROR: " + root, false));
        }
    }

    private void acceptLoop() {
        while (running.get()) {
            try (Socket client = serverSocket.accept()) {
                client.setTcpNoDelay(true);
                client.setSoTimeout(300_000);
                handleConnection(client);
            } catch (IOException e) {
                if (running.get()) {
                    LOGGER.warn("Client daemon socket error", e);
                }
            }
        }
    }

    private void handleConnection(Socket client) throws IOException {
        BufferedReader in = new BufferedReader(new InputStreamReader(client.getInputStream(), StandardCharsets.UTF_8));
        BufferedWriter out = new BufferedWriter(new OutputStreamWriter(client.getOutputStream(), StandardCharsets.UTF_8));
        String line;
        while ((line = in.readLine()) != null) {
            if (line.isBlank()) {
                continue;
            }
            lastActivityMs.set(System.currentTimeMillis());
            JsonObject resp;
            boolean shutdownAfter = false;
            try {
                JsonObject req = JsonParser.parseString(line).getAsJsonObject();
                String reqToken = req.has("token") ? req.get("token").getAsString() : "";
                if (!constantTimeEquals(token, reqToken)) {
                    resp = errorResp("INVALID_TOKEN", false);
                } else {
                    String cmd = req.get("cmd").getAsString();
                    if ("shutdown".equals(cmd)) {
                        resp = new JsonObject();
                        resp.addProperty("ok", true);
                        resp.addProperty("status", "SHUTTING_DOWN");
                        shutdownAfter = true;
                    } else {
                        CompletableFuture<JsonObject> fut = new CompletableFuture<>();
                        pendingQueue.offer(new PendingRequest(cmd, req, fut));
                        resp = fut.get(240, TimeUnit.SECONDS);
                        if (resp.has("fatal") && resp.get("fatal").getAsBoolean()) {
                            shutdownAfter = true;
                        }
                    }
                }
            } catch (Throwable t) {
                resp = errorResp("BAD_REQUEST: " + t, false);
            }
            out.write(COMPACT_GSON.toJson(resp));
            out.write('\n');
            out.flush();
            lastActivityMs.set(System.currentTimeMillis());
            if (shutdownAfter) {
                requestShutdown();
                return;
            }
        }
    }

    private JsonObject handlePing() throws Exception {
        JsonObject resp = new JsonObject();
        resp.addProperty("ok", !poisoned.get());
        resp.addProperty("pid", ProcessHandle.current().pid());
        resp.addProperty("swaps", swapCount.get());
        resp.addProperty("poisoned", poisoned.get());
        resp.addProperty("poisonReason", poisonReason);
        resp.addProperty("coverageProfiled", coverageProfiled);
        resp.add("memory", readMemoryJson(false));
        return resp;
    }

    private JsonObject handleGcMemory() throws Exception {
        JsonObject resp = new JsonObject();
        resp.addProperty("ok", !poisoned.get());
        resp.addProperty("swaps", swapCount.get());
        resp.add("memory", readMemoryJson(true));
        return resp;
    }

    // =========================================================================
    // Multi-tick job abstraction for client scenarios
    // =========================================================================
    private interface ActiveJob {
        boolean tick(Minecraft mc);
    }

    private ActiveJob startProfileCoverage(JsonObject req, CompletableFuture<JsonObject> future) throws Exception {
        if (poisoned.get()) {
            future.complete(errorResp("Daemon poisoned: " + poisonReason, true));
            return null;
        }
        long seed = req.has("seed") ? req.get("seed").getAsLong() : 20261226L;
        Path scratchDir = Path.of(req.get("scratchDir").getAsString());
        Files.createDirectories(scratchDir);
        return new ProfileCoverageJob(seed, scratchDir, future);
    }

    private ActiveJob startRunClean(JsonObject req, CompletableFuture<JsonObject> future) throws Exception {
        if (poisoned.get()) {
            future.complete(errorResp("Daemon poisoned: " + poisonReason, true));
            return null;
        }
        long seed = req.has("seed") ? req.get("seed").getAsLong() : 20261226L;
        String side = req.has("side") ? req.get("side").getAsString() : "forge-client";
        Path traceDir = Path.of(req.get("traceDir").getAsString());
        List<String> scenarios = readStringArray(req.getAsJsonArray("scenarios"));
        Files.createDirectories(traceDir);
        return new RunCleanJob(scenarios, seed, side, traceDir, future);
    }

    @SuppressWarnings("unchecked")
    private ActiveJob startSwapAndRun(JsonObject req, CompletableFuture<JsonObject> future) throws Exception {
        if (poisoned.get()) {
            future.complete(errorResp("Daemon poisoned: " + poisonReason, true));
            return null;
        }
        long tTransform0 = System.nanoTime();
        String mutId = req.get("id").getAsString();
        long seed = req.has("seed") ? req.get("seed").getAsLong() : 20261226L;
        String side = req.has("side") ? req.get("side").getAsString() : "mutated-forge-client";
        boolean selectByCoverage = !req.has("selectByCoverage") || req.get("selectByCoverage").getAsBoolean();
        boolean verifyRevertSelfCheck = !req.has("verifyRevertSelfCheck") || req.get("verifyRevertSelfCheck").getAsBoolean();
        boolean faultSkipRevert = req.has("faultInjectSkipRevert") && req.get("faultInjectSkipRevert").getAsBoolean();
        boolean faultSkipBcVerify = req.has("faultInjectSkipBytecodeVerify") && req.get("faultInjectSkipBytecodeVerify").getAsBoolean();

        Map<String, byte[]> cleanMap = decodeBase64Map(req.getAsJsonObject("cleanClasses"));
        Map<String, byte[]> mutatedMap = decodeBase64Map(req.getAsJsonObject("mutatedClasses"));
        if (!cleanMap.keySet().equals(mutatedMap.keySet())) {
            future.complete(needsRestartResp("inner/compiled class set changed", List.of(), List.of()));
            return null;
        }

        Map<String, byte[]> cleanTransByInternal = new LinkedHashMap<>();
        Map<String, byte[]> mutTransByInternal = new LinkedHashMap<>();
        for (String relPath : cleanMap.keySet()) {
            if (!relPath.endsWith(".class")) {
                continue;
            }
            String internalName = relPath.substring(0, relPath.length() - 6);
            byte[] cleanTrans = (byte[]) mTransformWithForge.invoke(null, internalName, cleanMap.get(relPath));
            byte[] mutTrans = (byte[]) mTransformWithForge.invoke(null, internalName, mutatedMap.get(relPath));
            cleanTransByInternal.put(internalName, cleanTrans);
            mutTransByInternal.put(internalName, mutTrans);
        }

        Map<String, byte[]> splicedToRedefine = new LinkedHashMap<>();
        List<String> allChangedMethodKeys = new ArrayList<>();
        Set<String> allChangedClasses = new LinkedHashSet<>();

        for (String internalName : cleanTransByInternal.keySet()) {
            byte[] cleanTrans = cleanTransByInternal.get(internalName);
            byte[] mutTrans = mutTransByInternal.get(internalName);

            String cleanDigest = (String) mClassBehaviorDigest.invoke(null, (Object) cleanTrans);
            String mutDigest = (String) mClassBehaviorDigest.invoke(null, (Object) mutTrans);
            if (cleanDigest.equals(mutDigest)) {
                continue;
            }
            allChangedClasses.add(internalName);

            Map<String, String> cM = (Map<String, String>) mMethodDigests.invoke(null, (Object) cleanTrans);
            Map<String, String> mM = (Map<String, String>) mMethodDigests.invoke(null, (Object) mutTrans);
            List<String> localChangedKeys = new ArrayList<>();
            for (String sig : cM.keySet()) {
                if (!cM.get(sig).equals(mM.get(sig))) {
                    localChangedKeys.add(internalName + "#" + sig);
                }
            }
            for (String sig : mM.keySet()) {
                if (!cM.containsKey(sig)) {
                    localChangedKeys.add(internalName + "#" + sig);
                }
            }

            Class<?> loaded = (Class<?>) mFindLoadedClass.invoke(null, internalName);
            byte[] origBytes = (byte[]) mGetOriginalBytes.invoke(null, internalName);
            if (loaded == null || origBytes == null) {
                if (selectByCoverage && coverageProfiled) {
                    List<String> cov = findCoveringScenarios(localChangedKeys, Set.of(internalName), true);
                    if (cov.isEmpty()) {
                        future.complete(noCoverageResp(localChangedKeys));
                        return null;
                    }
                }
                future.complete(needsRestartResp("target class not loaded in client daemon: " + internalName,
                        localChangedKeys, List.of()));
                return null;
            }

            String innerPrefix = internalName + "$";
            Map<String, byte[]> cleanInners = new LinkedHashMap<>();
            for (Map.Entry<String, byte[]> e : cleanTransByInternal.entrySet()) {
                if (e.getKey().startsWith(innerPrefix)) {
                    cleanInners.put(e.getKey(), e.getValue());
                }
            }
            Set<String> neededOrigInners = new LinkedHashSet<>(cleanInners.keySet());
            neededOrigInners.addAll((Set<String>) mReferencedInnerClasses.invoke(null, (Object) origBytes));
            Map<String, byte[]> origInners = loadOrigAuxiliaryClasses(neededOrigInners);

            Object spliceRes = mAnalyzeAndSplice.invoke(
                    null, origBytes, cleanTrans, mutTrans, loaded.getClassLoader(), cleanInners, origInners);
            boolean eligible = (boolean) spliceRes.getClass().getMethod("eligible").invoke(spliceRes);
            String reason = (String) spliceRes.getClass().getMethod("reason").invoke(spliceRes);
            List<String> changedSigs = (List<String>) spliceRes.getClass().getMethod("changedMethods").invoke(spliceRes);
            byte[] splicedBytes = (byte[]) spliceRes.getClass().getMethod("splicedBytes").invoke(spliceRes);

            for (String sig : changedSigs) {
                allChangedMethodKeys.add(internalName + "#" + sig);
            }
            if (!eligible) {
                if (selectByCoverage && coverageProfiled) {
                    List<String> cov = findCoveringScenarios(localChangedKeys, Set.of(internalName), true);
                    if (cov.isEmpty()) {
                        future.complete(noCoverageResp(localChangedKeys.isEmpty() ? List.of(internalName) : localChangedKeys));
                        return null;
                    }
                }
                future.complete(needsRestartResp(reason, localChangedKeys,
                        coverageProfiled ? findCoveringScenarios(localChangedKeys, Set.of(internalName), true) : List.of()));
                return null;
            }
            splicedToRedefine.put(internalName, splicedBytes);
        }

        if (splicedToRedefine.isEmpty()) {
            future.complete(needsRestartResp("no class bytecode changed after Forge ClassTransformer", List.of(), List.of()));
            return null;
        }

        List<String> targetScenarios;
        if (selectByCoverage && coverageProfiled) {
            targetScenarios = findCoveringScenarios(allChangedMethodKeys, allChangedClasses, false);
            if (targetScenarios.isEmpty()) {
                future.complete(noCoverageResp(allChangedMethodKeys));
                return null;
            }
        } else if (req.has("scenarios") && req.get("scenarios").isJsonArray()) {
            targetScenarios = readStringArray(req.getAsJsonArray("scenarios"));
        } else {
            targetScenarios = ClientScenarios.ALL;
        }
        double transformMs = (System.nanoTime() - tTransform0) / 1_000_000.0;

        long tSwapIn0 = System.nanoTime();
        List<String> swappedNames = new ArrayList<>(splicedToRedefine.keySet());
        try {
            mRedefine.invoke(null, splicedToRedefine);
        } catch (Throwable t) {
            Throwable cause = t.getCause() != null ? t.getCause() : t;
            future.complete(needsRestartResp("JVMTI redefineClasses rejected: " + cause,
                    allChangedMethodKeys, targetScenarios));
            return null;
        }
        double redefineInMs = (System.nanoTime() - tSwapIn0) / 1_000_000.0;

        Path mutatedTraceDir = Path.of(req.get("mutatedTraceDir").getAsString());
        Files.createDirectories(mutatedTraceDir);
        Path revertTraceDir = (verifyRevertSelfCheck && req.has("revertTraceDir"))
                ? Path.of(req.get("revertTraceDir").getAsString()) : null;

        return new SwapAndRunJob(
                mutId, seed, side, targetScenarios, swappedNames, allChangedMethodKeys,
                mutatedTraceDir, revertTraceDir, verifyRevertSelfCheck,
                faultSkipRevert, faultSkipBcVerify, transformMs, redefineInMs, future);
    }

    private final class ProfileCoverageJob implements ActiveJob {
        private enum Stage { WARMUP, PROFILE }

        private final long seed;
        private final Path scratchDir;
        private final CompletableFuture<JsonObject> future;
        private final long t0 = System.nanoTime();

        private Stage stage = Stage.WARMUP;
        private int idx = 0;
        private ClientScenarios.ScenarioTask task;
        private ClientScenarioContext ctx;
        private List<String> instrumented = List.of();
        private final Map<String, Set<String>> byScen = new LinkedHashMap<>();
        private final Map<String, List<String>> byMethod = new HashMap<>();
        private final Map<String, List<String>> byClass = new HashMap<>();

        ProfileCoverageJob(long seed, Path scratchDir, CompletableFuture<JsonObject> future) {
            this.seed = seed;
            this.scratchDir = scratchDir;
            this.future = future;
        }

        @Override
        @SuppressWarnings("unchecked")
        public boolean tick(Minecraft mc) {
            try {
                // Execute as many synchronous 1-tick scenarios as possible per client tick
                while (true) {
                    if (stage == Stage.WARMUP) {
                        if (idx >= ClientScenarios.ALL.size()) {
                            Set<String> candidates = collectPatchedCandidateClasses(
                                    userdevJarPath, forgeClientJarPath, forgeUniversalJarPath);
                            instrumented = (List<String>) mEnableCoverage.invoke(null, candidates);
                            stage = Stage.PROFILE;
                            idx = 0;
                            continue;
                        }
                        if (stepScenario(mc, scratchDir.resolve("warmup"), "coverage-warmup", false)) {
                            idx++;
                            continue;
                        }
                        return false;
                    } else {
                        if (idx >= ClientScenarios.ALL.size()) {
                            finishProfiling();
                            return true;
                        }
                        if (stepScenario(mc, scratchDir.resolve("profile"), "coverage-profile", true)) {
                            idx++;
                            continue;
                        }
                        return false;
                    }
                }
            } catch (Throwable t) {
                LOGGER.error("Client profile_coverage failed", t);
                abortTask(mc);
                try {
                    if (!instrumented.isEmpty()) {
                        mDisableCoverage.invoke(null, instrumented);
                    }
                } catch (Throwable ignored) {
                }
                future.complete(errorResp("PROFILE_FAILED: " + t, false));
                return true;
            }
        }

        @SuppressWarnings("unchecked")
        private boolean stepScenario(Minecraft mc, Path dir, String side, boolean recordCoverage) throws Exception {
            String scenName = ClientScenarios.ALL.get(idx);
            if (task == null) {
                if (mc.level != null && mc.player != null) {
                    ClientScenarios.stabilizeWorldAndPlayer(mc);
                }
                Files.createDirectories(dir);
                ctx = ClientScenarioContext.openTrace(mc, dir, scenName, seed, side);
                task = ClientScenarios.createTask(scenName, worldName);
                TraceLogAppender.bind(ctx);
                if (recordCoverage) {
                    mBeginRecording.invoke(null);
                }
            }
            boolean done;
            try {
                done = task.tick(mc, ctx);
            } catch (Throwable t) {
                if (recordCoverage) {
                    captureCoverage(scenName, (List<String>) mEndRecording.invoke(null));
                }
                abortTask(mc);
                throw t;
            }
            if (!done) {
                return false;
            }
            try {
                task.cleanup(mc);
            } catch (Throwable ignored) {
            }
            TraceLogAppender.unbind();
            if (recordCoverage) {
                captureCoverage(scenName, (List<String>) mEndRecording.invoke(null));
            }
            ctx.complete();
            ctx.close();
            task = null;
            ctx = null;
            return true;
        }

        private void captureCoverage(String scenName, List<String> hits) {
            Set<String> hitSet = new LinkedHashSet<>(hits);
            byScen.put(scenName, hitSet);
            Set<String> seenClasses = new HashSet<>();
            for (String mk : hitSet) {
                byMethod.computeIfAbsent(mk, k -> new ArrayList<>()).add(scenName);
                int hash = mk.indexOf('#');
                if (hash > 0) {
                    String cls = mk.substring(0, hash);
                    if (seenClasses.add(cls)) {
                        byClass.computeIfAbsent(cls, k -> new ArrayList<>()).add(scenName);
                    }
                }
            }
        }

        @SuppressWarnings("unchecked")
        private void finishProfiling() throws Exception {
            mDisableCoverage.invoke(null, instrumented);
            List<String> mismatches = (List<String>) mVerifyRestoredBytecode.invoke(null, instrumented);
            if (!mismatches.isEmpty()) {
                poisoned.set(true);
                poisonReason = "Client coverage probe restore failed: " + mismatches.get(0);
                future.complete(errorResp(poisonReason, true));
                return;
            }
            coverageByScenario = byScen;
            scenariosByMethod = byMethod;
            scenariosByClass = byClass;
            coverageProfiled = true;
            double elapsedMs = (System.nanoTime() - t0) / 1_000_000.0;

            JsonObject covObj = new JsonObject();
            for (Map.Entry<String, Set<String>> e : byScen.entrySet()) {
                JsonArray arr = new JsonArray();
                for (String m : e.getValue()) {
                    arr.add(m);
                }
                covObj.add(e.getKey(), arr);
            }
            JsonObject resp = new JsonObject();
            resp.addProperty("ok", true);
            resp.addProperty("instrumentedClasses", instrumented.size());
            resp.addProperty("uniqueMethodsExecuted", byMethod.size());
            resp.addProperty("profileMs", elapsedMs);
            resp.add("coverage", covObj);
            future.complete(resp);
        }

        private void abortTask(Minecraft mc) {
            if (task != null) {
                try {
                    task.cleanup(mc);
                } catch (Throwable ignored) {
                }
                task = null;
            }
            TraceLogAppender.unbind();
            if (ctx != null) {
                try {
                    ctx.close();
                } catch (Throwable ignored) {
                }
                ctx = null;
            }
        }
    }

    private final class RunCleanJob implements ActiveJob {
        private final List<String> scenarios;
        private final long seed;
        private final String side;
        private final Path traceDir;
        private final CompletableFuture<JsonObject> future;
        private final long t0 = System.nanoTime();
        private final JsonObject perScen = new JsonObject();

        private int idx = 0;
        private long scenT0 = 0L;
        private ClientScenarios.ScenarioTask task;
        private ClientScenarioContext ctx;

        RunCleanJob(List<String> scenarios, long seed, String side, Path traceDir, CompletableFuture<JsonObject> future) {
            this.scenarios = scenarios;
            this.seed = seed;
            this.side = side;
            this.traceDir = traceDir;
            this.future = future;
        }

        @Override
        public boolean tick(Minecraft mc) {
            try {
                while (idx < scenarios.size()) {
                    String scenName = scenarios.get(idx);
                    if (task == null) {
                        if (mc.level != null && mc.player != null) {
                            ClientScenarios.stabilizeWorldAndPlayer(mc);
                        }
                        scenT0 = System.nanoTime();
                        ctx = ClientScenarioContext.openTrace(mc, traceDir, scenName, seed, side);
                        task = ClientScenarios.createTask(scenName, worldName);
                        TraceLogAppender.bind(ctx);
                    }
                    boolean done = task.tick(mc, ctx);
                    if (!done) {
                        return false;
                    }
                    try {
                        task.cleanup(mc);
                    } catch (Throwable ignored) {
                    }
                    TraceLogAppender.unbind();
                    ctx.complete();
                    ctx.close();
                    perScen.addProperty(scenName, (System.nanoTime() - scenT0) / 1_000_000.0);
                    task = null;
                    ctx = null;
                    idx++;
                }
                JsonObject resp = new JsonObject();
                resp.addProperty("ok", true);
                resp.addProperty("elapsedMs", (System.nanoTime() - t0) / 1_000_000.0);
                resp.add("scenariosMs", perScen);
                resp.add("memory", readMemoryJson(false));
                future.complete(resp);
                return true;
            } catch (Throwable t) {
                LOGGER.error("Client run_clean failed", t);
                if (task != null) {
                    try { task.cleanup(mc); } catch (Throwable ignored) {}
                    task = null;
                }
                TraceLogAppender.unbind();
                if (ctx != null) {
                    try { ctx.crash(t); ctx.close(); } catch (Throwable ignored) {}
                    ctx = null;
                }
                future.complete(errorResp("RUN_CLEAN_FAILED: " + t, false));
                return true;
            }
        }
    }

    private final class SwapAndRunJob implements ActiveJob {
        private enum Stage { RUN_MUTATED, RUN_REVERT_CHECK }

        private final String mutId;
        private final long seed;
        private final String side;
        private final List<String> targetScenarios;
        private final List<String> swappedNames;
        private final List<String> changedMethodKeys;
        private final Path mutatedTraceDir;
        private final Path revertTraceDir;
        private final boolean verifyRevertSelfCheck;
        private final boolean faultSkipRevert;
        private final boolean faultSkipBcVerify;
        private final double transformMs;
        private final double redefineInMs;
        private final CompletableFuture<JsonObject> future;

        private Stage stage = Stage.RUN_MUTATED;
        private int idx = 0;
        private long tRunMut0 = System.nanoTime();
        private long tRunRev0 = 0L;
        private double runMutatedMs = 0.0;
        private double verifyBytecodeMs = 0.0;
        private long scenT0 = 0L;
        private final JsonObject mutScenMs = new JsonObject();
        private boolean scenarioCrashed = false;
        private boolean scenarioThrewError = false;
        private String crashDetail = "";

        private ClientScenarios.ScenarioTask task;
        private ClientScenarioContext ctx;

        SwapAndRunJob(String mutId, long seed, String side, List<String> targetScenarios,
                      List<String> swappedNames, List<String> changedMethodKeys,
                      Path mutatedTraceDir, Path revertTraceDir, boolean verifyRevertSelfCheck,
                      boolean faultSkipRevert, boolean faultSkipBcVerify,
                      double transformMs, double redefineInMs, CompletableFuture<JsonObject> future) {
            this.mutId = mutId;
            this.seed = seed;
            this.side = side;
            this.targetScenarios = targetScenarios;
            this.swappedNames = swappedNames;
            this.changedMethodKeys = changedMethodKeys;
            this.mutatedTraceDir = mutatedTraceDir;
            this.revertTraceDir = revertTraceDir;
            this.verifyRevertSelfCheck = verifyRevertSelfCheck;
            this.faultSkipRevert = faultSkipRevert;
            this.faultSkipBcVerify = faultSkipBcVerify;
            this.transformMs = transformMs;
            this.redefineInMs = redefineInMs;
            this.future = future;
        }

        @Override
        public boolean tick(Minecraft mc) {
            if (stage == Stage.RUN_MUTATED) {
                return tickMutated(mc);
            } else {
                return tickRevertCheck(mc);
            }
        }

        @SuppressWarnings("unchecked")
        private boolean tickMutated(Minecraft mc) {
            while (idx < targetScenarios.size()) {
                String scenName = targetScenarios.get(idx);
                if (task == null) {
                    try {
                        if (mc.level != null && mc.player != null) {
                            ClientScenarios.stabilizeWorldAndPlayer(mc);
                        }
                        scenT0 = System.nanoTime();
                        ctx = ClientScenarioContext.openTrace(mc, mutatedTraceDir, scenName, seed, side);
                        task = ClientScenarios.createTask(scenName, worldName);
                        TraceLogAppender.bind(ctx);
                    } catch (Throwable t) {
                        recordScenarioCrash(mc, scenName, t);
                        if (scenarioThrewError) {
                            break;
                        }
                        idx++;
                        continue;
                    }
                }
                boolean done;
                try {
                    done = task.tick(mc, ctx);
                } catch (Throwable t) {
                    recordScenarioCrash(mc, scenName, t);
                    if (scenarioThrewError) {
                        break;
                    }
                    idx++;
                    continue;
                }
                if (!done) {
                    return false;
                }
                try {
                    task.cleanup(mc);
                } catch (Throwable ignored) {
                }
                TraceLogAppender.unbind();
                try {
                    ctx.complete();
                    ctx.close();
                } catch (Throwable ignored) {
                }
                mutScenMs.addProperty(scenName, (System.nanoTime() - scenT0) / 1_000_000.0);
                task = null;
                ctx = null;
                idx++;
            }

            runMutatedMs = (System.nanoTime() - tRunMut0) / 1_000_000.0;

            // Swap BACK (always runs unless faultInjectSkipRevert is explicitly set)
            if (!faultSkipRevert) {
                try {
                    mRestoreOriginals.invoke(null, swappedNames);
                } catch (Throwable t) {
                    poisoned.set(true);
                    poisonReason = "restoreOriginals threw on " + mutId + ": " + t;
                }
            }
            if (poisoned.get()) {
                future.complete(errorResp("REVERT_FAILED: " + poisonReason, true));
                return true;
            }

            // Layer 2: JVMTI readback live bytecode verification
            long tVer0 = System.nanoTime();
            if (!faultSkipBcVerify) {
                try {
                    List<String> mismatches = (List<String>) mVerifyRestoredBytecode.invoke(null, swappedNames);
                    if (!mismatches.isEmpty()) {
                        poisoned.set(true);
                        poisonReason = "Bytecode readback mismatch after revert on " + mutId + ": " + mismatches;
                        future.complete(errorResp("REVERT_FAILED: " + poisonReason, true));
                        return true;
                    }
                } catch (Throwable t) {
                    poisoned.set(true);
                    poisonReason = "verifyRestoredBytecode threw on " + mutId + ": " + t;
                    future.complete(errorResp("REVERT_FAILED: " + poisonReason, true));
                    return true;
                }
            }
            verifyBytecodeMs = (System.nanoTime() - tVer0) / 1_000_000.0;

            // If mutated scenario broke the world/player connection, force daemon recycle + restart confirmation
            if (mc.level == null || mc.player == null) {
                scenarioCrashed = true;
                scenarioThrewError = true;
                if (crashDetail.isEmpty()) {
                    crashDetail = "client disconnected from world during mutated run";
                }
            }

            if (verifyRevertSelfCheck && !scenarioThrewError && revertTraceDir != null) {
                try {
                    Files.createDirectories(revertTraceDir);
                } catch (IOException e) {
                    future.complete(errorResp("Failed creating revertTraceDir: " + e, false));
                    return true;
                }
                stage = Stage.RUN_REVERT_CHECK;
                idx = 0;
                tRunRev0 = System.nanoTime();
                return tickRevertCheck(mc);
            }

            completeOk(0.0);
            return true;
        }

        private boolean tickRevertCheck(Minecraft mc) {
            try {
                while (idx < targetScenarios.size()) {
                    String scenName = targetScenarios.get(idx);
                    if (task == null) {
                        if (mc.level != null && mc.player != null) {
                            ClientScenarios.stabilizeWorldAndPlayer(mc);
                        }
                        ctx = ClientScenarioContext.openTrace(mc, revertTraceDir, scenName, seed, "forge-client");
                        task = ClientScenarios.createTask(scenName, worldName);
                        TraceLogAppender.bind(ctx);
                    }
                    boolean done = task.tick(mc, ctx);
                    if (!done) {
                        return false;
                    }
                    try {
                        task.cleanup(mc);
                    } catch (Throwable ignored) {
                    }
                    TraceLogAppender.unbind();
                    ctx.complete();
                    ctx.close();
                    task = null;
                    ctx = null;
                    idx++;
                }
                double revMs = (System.nanoTime() - tRunRev0) / 1_000_000.0;
                completeOk(revMs);
                return true;
            } catch (Throwable t) {
                LOGGER.error("Client post-revert self-check crashed on {}", mutId, t);
                if (task != null) {
                    try { task.cleanup(mc); } catch (Throwable ignored) {}
                    task = null;
                }
                TraceLogAppender.unbind();
                if (ctx != null) {
                    try { ctx.crash(t); ctx.close(); } catch (Throwable ignored) {}
                    ctx = null;
                }
                poisoned.set(true);
                poisonReason = "Post-revert self-check crashed on " + mutId + ": " + t;
                future.complete(errorResp("REVERT_FAILED: " + poisonReason, true));
                return true;
            }
        }

        private void recordScenarioCrash(Minecraft mc, String scenName, Throwable t) {
            LOGGER.error("Client scenario {} crashed in daemon during {}", scenName, mutId, t);
            if (task != null) {
                try { task.cleanup(mc); } catch (Throwable ignored) {}
                task = null;
            }
            TraceLogAppender.unbind();
            if (ctx != null) {
                try { ctx.crash(t); ctx.close(); } catch (Throwable ignored) {}
                ctx = null;
            }
            scenarioCrashed = true;
            if (t instanceof Error) {
                scenarioThrewError = true;
            }
            if (crashDetail.isEmpty()) {
                crashDetail = t.toString();
            }
        }

        private void completeOk(double runRevertCheckMs) {
            int totalSwaps = swapCount.incrementAndGet();
            JsonObject timings = new JsonObject();
            timings.addProperty("transformMs", transformMs);
            timings.addProperty("redefineInMs", redefineInMs);
            timings.addProperty("runMutatedMs", runMutatedMs);
            timings.addProperty("verifyBytecodeMs", verifyBytecodeMs);
            timings.addProperty("runRevertCheckMs", runRevertCheckMs);
            timings.add("mutatedScenariosMs", mutScenMs);

            JsonObject resp = new JsonObject();
            resp.addProperty("ok", true);
            resp.addProperty("status", "OK");
            resp.add("changedMethods", toJsonArray(changedMethodKeys));
            resp.add("coveringScenarios", toJsonArray(targetScenarios));
            resp.addProperty("scenarioCrashed", scenarioCrashed);
            resp.addProperty("scenarioThrewError", scenarioThrewError);
            resp.addProperty("crashDetail", crashDetail);
            resp.addProperty("swapCount", totalSwaps);
            resp.add("timings", timings);
            try {
                resp.add("memory", readMemoryJson(false));
            } catch (Exception ignored) {
            }
            future.complete(resp);
        }
    }

    private List<String> findCoveringScenarios(List<String> methodKeys, Set<String> classes, boolean includeClassFallback) {
        Set<String> hit = new HashSet<>();
        for (String mk : methodKeys) {
            List<String> scs = scenariosByMethod.get(mk);
            if (scs != null) {
                hit.addAll(scs);
            }
        }
        if (hit.isEmpty() && includeClassFallback) {
            for (String cls : classes) {
                List<String> scs = scenariosByClass.get(cls);
                if (scs != null) {
                    hit.addAll(scs);
                }
            }
        }
        List<String> ordered = new ArrayList<>();
        for (String s : ClientScenarios.ALL) {
            if (hit.contains(s)) {
                ordered.add(s);
            }
        }
        return ordered;
    }

    @SuppressWarnings("unchecked")
    private Map<String, byte[]> loadOrigAuxiliaryClasses(Set<String> internalNames) throws Exception {
        if (internalNames.isEmpty()) {
            return Map.of();
        }
        Map<String, byte[]> out = new LinkedHashMap<>();
        List<String> missing = new ArrayList<>();
        for (String name : internalNames) {
            byte[] b = (byte[]) mGetOriginalBytes.invoke(null, name);
            if (b != null) {
                out.put(name, b);
            } else {
                missing.add(name);
            }
        }
        if (!missing.isEmpty()) {
            for (String jarPath : List.of(forgeClientJarPath, forgeUniversalJarPath)) {
                if (jarPath == null || jarPath.isBlank() || !Files.exists(Path.of(jarPath))) {
                    continue;
                }
                try (ZipFile zf = new ZipFile(jarPath)) {
                    for (String name : missing) {
                        if (out.containsKey(name)) {
                            continue;
                        }
                        ZipEntry ze = zf.getEntry(name + ".class");
                        if (ze != null) {
                            byte[] raw = zf.getInputStream(ze).readAllBytes();
                            byte[] trans = (byte[]) mTransformWithForge.invoke(null, name, raw);
                            out.put(name, trans != null ? trans : raw);
                        }
                    }
                }
            }
        }
        return out;
    }

    @SuppressWarnings("unchecked")
    private JsonObject readMemoryJson(boolean runGc) throws Exception {
        Map<String, Long> stats = (Map<String, Long>) mMemoryStats.invoke(null, runGc);
        JsonObject obj = new JsonObject();
        for (Map.Entry<String, Long> e : stats.entrySet()) {
            obj.addProperty(e.getKey(), e.getValue());
        }
        return obj;
    }

    private static Set<String> collectPatchedCandidateClasses(String userdevJarPath, String forgeClientJarPath,
                                                              String forgeUniversalJarPath) throws IOException {
        Set<String> patchedRoots = new HashSet<>();
        if (userdevJarPath != null && !userdevJarPath.isBlank() && Files.exists(Path.of(userdevJarPath))) {
            try (ZipFile ud = new ZipFile(userdevJarPath)) {
                Enumeration<? extends ZipEntry> en = ud.entries();
                while (en.hasMoreElements()) {
                    String n = en.nextElement().getName();
                    if (n.startsWith("patches/") && n.endsWith(".java.patch")) {
                        patchedRoots.add(n.substring("patches/".length(), n.length() - ".java.patch".length()));
                    }
                }
            }
        }
        Set<String> out = new LinkedHashSet<>();
        if (forgeClientJarPath != null && !forgeClientJarPath.isBlank() && Files.exists(Path.of(forgeClientJarPath))) {
            try (ZipFile zf = new ZipFile(forgeClientJarPath)) {
                Enumeration<? extends ZipEntry> en = zf.entries();
                while (en.hasMoreElements()) {
                    String n = en.nextElement().getName();
                    if (!n.endsWith(".class") || n.endsWith("module-info.class") || n.endsWith("package-info.class")) {
                        continue;
                    }
                    String internal = n.substring(0, n.length() - 6);
                    if (patchedRoots.isEmpty()) {
                        out.add(internal);
                    } else {
                        int dollar = internal.indexOf('$');
                        String topLevel = dollar >= 0 ? internal.substring(0, dollar) : internal;
                        if (patchedRoots.contains(topLevel)) {
                            out.add(internal);
                        }
                    }
                }
            }
        }
        if (forgeUniversalJarPath != null && !forgeUniversalJarPath.isBlank()
                && Files.exists(Path.of(forgeUniversalJarPath))) {
            try (ZipFile zf = new ZipFile(forgeUniversalJarPath)) {
                Enumeration<? extends ZipEntry> en = zf.entries();
                while (en.hasMoreElements()) {
                    String n = en.nextElement().getName();
                    if (!n.endsWith(".class") || n.endsWith("module-info.class") || n.endsWith("package-info.class")) {
                        continue;
                    }
                    String internal = n.substring(0, n.length() - 6);
                    if (internal.startsWith("net/minecraftforge/client/")
                            || internal.startsWith("net/minecraftforge/common/")
                            || internal.startsWith("net/minecraftforge/event/")
                            || internal.startsWith("net/minecraftforge/network/")) {
                        out.add(internal);
                    }
                }
            }
        }
        return out;
    }

    private static Map<String, byte[]> decodeBase64Map(JsonObject obj) {
        Map<String, byte[]> out = new LinkedHashMap<>();
        for (Map.Entry<String, JsonElement> e : obj.entrySet()) {
            out.put(e.getKey(), Base64.getDecoder().decode(e.getValue().getAsString()));
        }
        return out;
    }

    private static List<String> readStringArray(JsonArray arr) {
        List<String> out = new ArrayList<>();
        if (arr != null) {
            for (JsonElement e : arr) {
                out.add(e.getAsString());
            }
        }
        return out;
    }

    private static JsonArray toJsonArray(List<String> list) {
        JsonArray arr = new JsonArray();
        for (String s : list) {
            arr.add(s);
        }
        return arr;
    }

    private static JsonObject needsRestartResp(String reason, List<String> changedMethods, List<String> covering) {
        JsonObject resp = new JsonObject();
        resp.addProperty("ok", true);
        resp.addProperty("status", "NEEDS_RESTART");
        resp.addProperty("reason", reason);
        resp.add("changedMethods", toJsonArray(changedMethods));
        resp.add("coveringScenarios", toJsonArray(covering));
        return resp;
    }

    private static JsonObject noCoverageResp(List<String> changedMethods) {
        JsonObject resp = new JsonObject();
        resp.addProperty("ok", true);
        resp.addProperty("status", "NO_COVERAGE");
        resp.add("changedMethods", toJsonArray(changedMethods));
        resp.add("coveringScenarios", new JsonArray());
        return resp;
    }

    private static JsonObject errorResp(String message, boolean fatal) {
        JsonObject resp = new JsonObject();
        resp.addProperty("ok", false);
        resp.addProperty("status", fatal ? "REVERT_FAILED" : "ERROR");
        resp.addProperty("fatal", fatal);
        resp.addProperty("error", message);
        return resp;
    }

    private static boolean constantTimeEquals(String a, String b) {
        return MessageDigest.isEqual(
                a.getBytes(StandardCharsets.UTF_8),
                b.getBytes(StandardCharsets.UTF_8));
    }
}
