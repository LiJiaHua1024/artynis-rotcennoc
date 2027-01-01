package io.github.lijiahua1024.rotcennoc.verifier.harness;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.block.entity.BlockEntity;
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
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Resident loopback JSON-line TCP server running inside a Forge 47.4.32 server JVM.
 *
 * Dispatches all scenario execution, JVMTI class hot-swaps, bytecode readback verification,
 * and coverage profiling onto the Minecraft server thread via {@code server.execute(...)}.
 */
public final class DaemonServer {
    private static final Logger LOGGER = LoggerFactory.getLogger("rotcennoc_daemon");
    private static final Gson COMPACT_GSON = new GsonBuilder().disableHtmlEscaping().create();
    private static final Gson PRETTY_GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
    private static final String SAVE_RELOAD = "s09_block_entity_save_reload";
    private static final long RELOAD_TICK_OFFSET = 100L;

    private final MinecraftServer server;
    private final ServerLevel level;
    private final String token;
    private final Path readyFile;
    private final long idleTimeoutMs;
    private final String forgeServerJarPath;
    private final String forgeUniversalJarPath;
    private final String userdevJarPath;

    private final AtomicBoolean running = new AtomicBoolean(false);
    private final AtomicBoolean poisoned = new AtomicBoolean(false);
    private final AtomicInteger swapCount = new AtomicInteger(0);
    private final AtomicLong lastActivityMs = new AtomicLong(System.currentTimeMillis());

    private ServerSocket serverSocket;
    private volatile String poisonReason = "";

    // Coverage maps populated by profile_coverage
    private volatile boolean coverageProfiled = false;
    private volatile Map<String, Set<String>> coverageByScenario = Map.of();
    private volatile Map<String, List<String>> scenariosByMethod = Map.of();
    private volatile Map<String, List<String>> scenariosByClass = Map.of();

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

    public DaemonServer(MinecraftServer server, ServerLevel level, String token, Path readyFile,
                        long idleTimeoutSec, String forgeServerJarPath, String forgeUniversalJarPath,
                        String userdevJarPath) throws Exception {
        this.server = server;
        this.level = level;
        this.token = token;
        this.readyFile = readyFile;
        this.idleTimeoutMs = Math.max(10L, idleTimeoutSec) * 1000L;
        this.forgeServerJarPath = forgeServerJarPath;
        this.forgeUniversalJarPath = forgeUniversalJarPath;
        this.userdevJarPath = userdevJarPath;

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
        // Initialize ModLauncher ClassTransformer handle on server thread
        Method initMl = agentCls.getMethod("initAndInspectModLauncher", Class.class);
        initMl.invoke(null, LivingEntity.class);

        serverSocket = new ServerSocket(requestedPort, 16, InetAddress.getByName("127.0.0.1"));
        int boundPort = serverSocket.getLocalPort();
        running.set(true);
        lastActivityMs.set(System.currentTimeMillis());

        Thread acceptor = new Thread(this::acceptLoop, "RotcennocVerifierDaemon");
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
        LOGGER.info("Verifier daemon listening on 127.0.0.1:{} (pid={})", boundPort, ProcessHandle.current().pid());
    }

    public void checkIdleTimeout() {
        if (!running.get()) {
            return;
        }
        if (System.currentTimeMillis() - lastActivityMs.get() > idleTimeoutMs) {
            LOGGER.info("Verifier daemon idle timeout ({} ms) reached; shutting down.", idleTimeoutMs);
            stopServer();
        }
    }

    private void stopServer() {
        if (running.compareAndSet(true, false)) {
            try {
                if (serverSocket != null) {
                    serverSocket.close();
                }
            } catch (IOException ignored) {
            }
            server.halt(false);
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
                    LOGGER.warn("Daemon socket error", e);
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
                        server.execute(() -> {
                            try {
                                fut.complete(dispatchOnServerThread(cmd, req));
                            } catch (Throwable t) {
                                Throwable root = (t instanceof java.lang.reflect.InvocationTargetException ite && ite.getCause() != null)
                                        ? ite.getCause() : t;
                                LOGGER.error("Daemon command {} failed", cmd, root);
                                fut.complete(errorResp("SERVER_ERROR: " + root, false));
                            }
                        });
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
                stopServer();
                return;
            }
        }
    }

    private JsonObject dispatchOnServerThread(String cmd, JsonObject req) throws Exception {
        return switch (cmd) {
            case "ping" -> handlePing();
            case "gc_memory" -> handleGcMemory();
            case "profile_coverage" -> handleProfileCoverage(req);
            case "run_clean" -> handleRunClean(req);
            case "swap_and_run" -> handleSwapAndRun(req);
            default -> errorResp("Unknown command: " + cmd, false);
        };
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

    @SuppressWarnings("unchecked")
    private JsonObject handleProfileCoverage(JsonObject req) throws Exception {
        if (poisoned.get()) {
            return errorResp("Daemon poisoned: " + poisonReason, true);
        }
        long t0 = System.nanoTime();
        long seed = req.has("seed") ? req.get("seed").getAsLong() : 20261226L;
        Path scratchDir = Path.of(req.get("scratchDir").getAsString());
        Files.createDirectories(scratchDir);

        List<String> allKnown = allScenarioNames();
        // Warm-load all scenarios cleanly first so every class referenced by any scenario is loaded in JVM
        for (String scen : allKnown) {
            WorldResetter.resetBeforeScenario(server, level, seed, scen);
            runScenarioSinglePass(scen, scratchDir.resolve("warmup"), seed, "coverage-warmup", false);
        }
        WorldResetter.resetAfterRun(server, level, seed);

        // Collect all patched Minecraft classes (from userdev.jar patches/*.java.patch + inner classes
        // present in forgeServerJar) plus core Forge API classes in forgeUniversalJar.
        Set<String> candidates = collectPatchedCandidateClasses(userdevJarPath, forgeServerJarPath, forgeUniversalJarPath);

        List<String> instrumented = (List<String>) mEnableCoverage.invoke(null, candidates);
        Map<String, Set<String>> byScen = new LinkedHashMap<>();
        Map<String, List<String>> byMethod = new HashMap<>();
        Map<String, List<String>> byClass = new HashMap<>();
        try {
            for (String scen : allKnown) {
                WorldResetter.resetBeforeScenario(server, level, seed, scen);
                mBeginRecording.invoke(null);
                try {
                    runScenarioSinglePass(scen, scratchDir.resolve("profile"), seed, "coverage-profile", false);
                } finally {
                    List<String> hits = (List<String>) mEndRecording.invoke(null);
                    Set<String> hitSet = new LinkedHashSet<>(hits);
                    byScen.put(scen, hitSet);
                    Set<String> seenClasses = new HashSet<>();
                    for (String mk : hitSet) {
                        byMethod.computeIfAbsent(mk, k -> new ArrayList<>()).add(scen);
                        int hash = mk.indexOf('#');
                        if (hash > 0) {
                            String cls = mk.substring(0, hash);
                            if (seenClasses.add(cls)) {
                                byClass.computeIfAbsent(cls, k -> new ArrayList<>()).add(scen);
                            }
                        }
                    }
                }
            }
        } finally {
            mDisableCoverage.invoke(null, instrumented);
            WorldResetter.resetAfterRun(server, level, seed);
        }

        List<String> mismatches = (List<String>) mVerifyRestoredBytecode.invoke(null, instrumented);
        if (!mismatches.isEmpty()) {
            poisoned.set(true);
            poisonReason = "Coverage probe restore failed: " + mismatches.get(0);
            return errorResp(poisonReason, true);
        }

        this.coverageByScenario = byScen;
        this.scenariosByMethod = byMethod;
        this.scenariosByClass = byClass;
        this.coverageProfiled = true;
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
        return resp;
    }

    private JsonObject handleRunClean(JsonObject req) throws Exception {
        if (poisoned.get()) {
            return errorResp("Daemon poisoned: " + poisonReason, true);
        }
        long t0 = System.nanoTime();
        long seed = req.has("seed") ? req.get("seed").getAsLong() : 20261226L;
        String side = req.has("side") ? req.get("side").getAsString() : "forge-server";
        Path traceDir = Path.of(req.get("traceDir").getAsString());
        List<String> scenarios = readStringArray(req.getAsJsonArray("scenarios"));
        Files.createDirectories(traceDir);

        JsonObject perScen = new JsonObject();
        for (String scen : scenarios) {
            WorldResetter.resetBeforeScenario(server, level, seed, scen);
            long s0 = System.nanoTime();
            runScenarioSinglePass(scen, traceDir, seed, side, true);
            perScen.addProperty(scen, (System.nanoTime() - s0) / 1_000_000.0);
        }
        WorldResetter.resetAfterRun(server, level, seed);

        JsonObject resp = new JsonObject();
        resp.addProperty("ok", true);
        resp.addProperty("elapsedMs", (System.nanoTime() - t0) / 1_000_000.0);
        resp.add("scenariosMs", perScen);
        resp.add("memory", readMemoryJson(false));
        return resp;
    }

    @SuppressWarnings("unchecked")
    private JsonObject handleSwapAndRun(JsonObject req) throws Exception {
        if (poisoned.get()) {
            return errorResp("Daemon poisoned: " + poisonReason, true);
        }
        long tTransform0 = System.nanoTime();
        String mutId = req.get("id").getAsString();
        long seed = req.has("seed") ? req.get("seed").getAsLong() : 20261226L;
        String side = req.has("side") ? req.get("side").getAsString() : "mutated-forge";
        boolean selectByCoverage = !req.has("selectByCoverage") || req.get("selectByCoverage").getAsBoolean();
        boolean verifyRevertSelfCheck = !req.has("verifyRevertSelfCheck") || req.get("verifyRevertSelfCheck").getAsBoolean();
        boolean faultSkipRevert = req.has("faultInjectSkipRevert") && req.get("faultInjectSkipRevert").getAsBoolean();
        boolean faultSkipBcVerify = req.has("faultInjectSkipBytecodeVerify") && req.get("faultInjectSkipBytecodeVerify").getAsBoolean();

        Map<String, byte[]> cleanMap = decodeBase64Map(req.getAsJsonObject("cleanClasses"));
        Map<String, byte[]> mutatedMap = decodeBase64Map(req.getAsJsonObject("mutatedClasses"));
        if (!cleanMap.keySet().equals(mutatedMap.keySet())) {
            return needsRestartResp("inner/compiled class set changed", List.of(), List.of());
        }

        // Transform every compiled class through Forge's live ModLauncher ClassTransformer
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

            // Compute changed method keys even before checking loaded status so we can report NO_COVERAGE cleanly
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
                        return noCoverageResp(localChangedKeys);
                    }
                }
                return needsRestartResp("target class not loaded in daemon: " + internalName, localChangedKeys, List.of());
            }

            // Collect companion inner classes (for synthetic enum $SwitchMap$ field remapping)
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
                // If structural change on a class that no scenario ever executes, still report NO_COVERAGE
                if (selectByCoverage && coverageProfiled) {
                    List<String> cov = findCoveringScenarios(localChangedKeys, Set.of(internalName), true);
                    if (cov.isEmpty()) {
                        return noCoverageResp(localChangedKeys.isEmpty() ? List.of(internalName) : localChangedKeys);
                    }
                }
                return needsRestartResp(reason, localChangedKeys,
                        coverageProfiled ? findCoveringScenarios(localChangedKeys, Set.of(internalName), true) : List.of());
            }
            splicedToRedefine.put(internalName, splicedBytes);
        }

        if (splicedToRedefine.isEmpty()) {
            return needsRestartResp("no class bytecode changed after Forge ClassTransformer", List.of(), List.of());
        }

        List<String> targetScenarios;
        if (selectByCoverage && coverageProfiled) {
            targetScenarios = findCoveringScenarios(allChangedMethodKeys, allChangedClasses, false);
            if (targetScenarios.isEmpty()) {
                return noCoverageResp(allChangedMethodKeys);
            }
        } else if (req.has("scenarios") && req.get("scenarios").isJsonArray()) {
            targetScenarios = readStringArray(req.getAsJsonArray("scenarios"));
        } else {
            targetScenarios = Scenarios.ALL;
        }
        double transformMs = (System.nanoTime() - tTransform0) / 1_000_000.0;

        // Swap IN
        long tSwapIn0 = System.nanoTime();
        List<String> swappedNames = new ArrayList<>(splicedToRedefine.keySet());
        try {
            mRedefine.invoke(null, splicedToRedefine);
        } catch (Throwable t) {
            Throwable cause = t.getCause() != null ? t.getCause() : t;
            return needsRestartResp("JVMTI redefineClasses rejected: " + cause, allChangedMethodKeys, targetScenarios);
        }
        double redefineInMs = (System.nanoTime() - tSwapIn0) / 1_000_000.0;

        // Execute target scenarios under mutation
        Path mutatedTraceDir = Path.of(req.get("mutatedTraceDir").getAsString());
        Files.createDirectories(mutatedTraceDir);
        long tRunMut0 = System.nanoTime();
        boolean scenarioCrashed = false;
        boolean scenarioThrewError = false;
        String crashDetail = "";
        JsonObject mutScenMs = new JsonObject();
        boolean s09NeedsRestart = false;
        try {
            for (String scen : targetScenarios) {
                WorldResetter.resetBeforeScenario(server, level, seed, scen);
                long s0 = System.nanoTime();
                ScenarioRunOutcome out = runScenarioSinglePass(scen, mutatedTraceDir, seed, side, true);
                mutScenMs.addProperty(scen, (System.nanoTime() - s0) / 1_000_000.0);
                if (out.needsRestart) {
                    s09NeedsRestart = true;
                    break;
                }
                if (out.crashed) {
                    scenarioCrashed = true;
                    crashDetail = out.errorText;
                }
                if (out.threwError) {
                    scenarioThrewError = true;
                    break;
                }
            }
        } catch (Throwable t) {
            LOGGER.error("Uncaught throwable during mutated run of {}", mutId, t);
            scenarioCrashed = true;
            scenarioThrewError = (t instanceof Error) || scenarioThrewError;
            crashDetail = t.toString();
        } finally {
            // Swap BACK (always runs unless faultInjectSkipRevert is explicitly set for Criterion 4 testing)
            long tRestore0 = System.nanoTime();
            if (!faultSkipRevert) {
                try {
                    mRestoreOriginals.invoke(null, swappedNames);
                } catch (Throwable t) {
                    poisoned.set(true);
                    poisonReason = "restoreOriginals threw on " + mutId + ": " + t;
                }
            }
            double restoreMs = (System.nanoTime() - tRestore0) / 1_000_000.0;
            LOGGER.debug("Restored {} class(es) for {} in {} ms (faultSkipRevert={})",
                    swappedNames.size(), mutId, String.format("%.2f", restoreMs), faultSkipRevert);
        }
        double runMutatedMs = (System.nanoTime() - tRunMut0) / 1_000_000.0;

        if (poisoned.get()) {
            return errorResp("REVERT_FAILED: " + poisonReason, true);
        }

        // Layer 2: JVMTI readback live bytecode verification
        long tVer0 = System.nanoTime();
        if (!faultSkipBcVerify) {
            List<String> mismatches = (List<String>) mVerifyRestoredBytecode.invoke(null, swappedNames);
            if (!mismatches.isEmpty()) {
                poisoned.set(true);
                poisonReason = "Bytecode readback mismatch after revert on " + mutId + ": " + mismatches;
                return errorResp("REVERT_FAILED: " + poisonReason, true);
            }
        }
        double verifyBytecodeMs = (System.nanoTime() - tVer0) / 1_000_000.0;

        WorldResetter.resetAfterRun(server, level, seed);

        if (s09NeedsRestart) {
            return needsRestartResp("save-reload scenario requires fresh JVM restart",
                    allChangedMethodKeys, targetScenarios);
        }

        // Layer 3: Post-revert self-comparison trace collection (client compares against baseline with CompareMain)
        double runRevertCheckMs = 0.0;
        if (verifyRevertSelfCheck && !scenarioThrewError && req.has("revertTraceDir")) {
            Path revertTraceDir = Path.of(req.get("revertTraceDir").getAsString());
            Files.createDirectories(revertTraceDir);
            long tRev0 = System.nanoTime();
            for (String scen : targetScenarios) {
                WorldResetter.resetBeforeScenario(server, level, seed, scen);
                runScenarioSinglePass(scen, revertTraceDir, seed, "forge-server", true);
            }
            WorldResetter.resetAfterRun(server, level, seed);
            runRevertCheckMs = (System.nanoTime() - tRev0) / 1_000_000.0;
        }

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
        resp.add("changedMethods", toJsonArray(allChangedMethodKeys));
        resp.add("coveringScenarios", toJsonArray(targetScenarios));
        resp.addProperty("scenarioCrashed", scenarioCrashed);
        resp.addProperty("scenarioThrewError", scenarioThrewError);
        resp.addProperty("crashDetail", crashDetail);
        resp.addProperty("swapCount", totalSwaps);
        resp.add("timings", timings);
        resp.add("memory", readMemoryJson(false));
        return resp;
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
        for (String s : allScenarioNames()) {
            if (hit.contains(s)) {
                ordered.add(s);
            }
        }
        return ordered;
    }

    private static List<String> allScenarioNames() {
        List<String> all = new ArrayList<>(Scenarios.ALL);
        all.addAll(QuestionScenarioRegistry.allIds());
        return all;
    }

    private record ScenarioRunOutcome(boolean crashed, boolean threwError, boolean needsRestart, String errorText) {
    }

    private ScenarioRunOutcome runScenarioSinglePass(String name, Path outDir, long seed, String side,
                                                     boolean requireFreshS09Reload)
            throws IOException {
        Files.createDirectories(outDir);
        if (SAVE_RELOAD.equals(name)) {
            return runS09SaveUnloadReload(outDir, seed, side, requireFreshS09Reload);
        }
        Path traceFile = outDir.resolve(name + ".jsonl");
        try (ScenarioContext ctx = ScenarioContext.openTrace(server, traceFile, name, seed, side)) {
            TraceLogAppender.bind(ctx);
            try {
                Scenarios.runMain(name, server, level, ctx, seed);
                ctx.complete();
                return new ScenarioRunOutcome(false, false, false, "");
            } catch (Throwable t) {
                LOGGER.error("Scenario {} crashed in daemon", name, t);
                ctx.crash(t);
                return new ScenarioRunOutcome(true, t instanceof Error, false, t.toString());
            } finally {
                TraceLogAppender.unbind();
            }
        }
    }

    private ScenarioRunOutcome runS09SaveUnloadReload(Path outDir, long seed, String side,
                                                      boolean requireFreshReload) throws IOException {
        Path stageFile = outDir.resolve(SAVE_RELOAD + ".phase1.stage");
        Path traceFile = outDir.resolve(SAVE_RELOAD + ".jsonl");
        Files.deleteIfExists(stageFile);
        Files.deleteIfExists(traceFile);

        BlockEntity beforeBe = null;
        try (ScenarioContext ctx = ScenarioContext.openStage(server, stageFile)) {
            TraceLogAppender.bind(ctx);
            try {
                Scenarios.runMain(SAVE_RELOAD, server, level, ctx, seed);
                beforeBe = level.getBlockEntity(Scenarios.S09_BE_POS);
            } catch (Throwable t) {
                LOGGER.error("Scenario {} save phase crashed in daemon", SAVE_RELOAD, t);
                TraceLogAppender.unbind();
                try (ScenarioContext crashCtx = ScenarioContext.openReloadTrace(
                        server, stageFile, traceFile, SAVE_RELOAD, seed, side, RELOAD_TICK_OFFSET)) {
                    crashCtx.crash(t);
                }
                Files.deleteIfExists(stageFile);
                return new ScenarioRunOutcome(true, t instanceof Error, false, t.toString());
            } finally {
                TraceLogAppender.unbind();
            }
        }

        // True chunk unload & disk reload (with TraceLogAppender unbound, matching real restart)
        WorldResetter.UnloadStats unload = WorldResetter.unloadAndReloadS09Chunk(server, level, beforeBe);
        if (requireFreshReload && (!unload.evicted() || !unload.newInstance())) {
            Files.deleteIfExists(stageFile);
            return new ScenarioRunOutcome(false, false, true,
                    "s09 chunk did not evict in-process (evicted=" + unload.evicted()
                            + ", newInstance=" + unload.newInstance() + ")");
        }

        try (ScenarioContext ctx = ScenarioContext.openReloadTrace(
                server, stageFile, traceFile, SAVE_RELOAD, seed, side, RELOAD_TICK_OFFSET)) {
            TraceLogAppender.bind(ctx);
            try {
                Scenarios.runReload(SAVE_RELOAD, server, level, ctx);
                ctx.complete();
                return new ScenarioRunOutcome(false, false, false, "");
            } catch (Throwable t) {
                LOGGER.error("Scenario {} reload phase crashed in daemon", SAVE_RELOAD, t);
                ctx.crash(t);
                return new ScenarioRunOutcome(true, t instanceof Error, false, t.toString());
            } finally {
                TraceLogAppender.unbind();
            }
        } finally {
            Files.deleteIfExists(stageFile);
        }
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
            for (String jarPath : List.of(forgeServerJarPath, forgeUniversalJarPath)) {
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

    private static Set<String> collectPatchedCandidateClasses(String userdevJarPath, String forgeServerJarPath,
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
        if (forgeServerJarPath != null && !forgeServerJarPath.isBlank() && Files.exists(Path.of(forgeServerJarPath))) {
            try (ZipFile zf = new ZipFile(forgeServerJarPath)) {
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
                    if (internal.startsWith("net/minecraftforge/common/")
                            || internal.startsWith("net/minecraftforge/event/")
                            || internal.startsWith("net/minecraftforge/network/")
                            || internal.startsWith("net/minecraftforge/registries/")) {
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
