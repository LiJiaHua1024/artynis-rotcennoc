package io.github.lijiahua1024.rotcennoc.verifier;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.lijiahua1024.rotcennoc.verifier.agent.BytecodeUtils;
import io.github.lijiahua1024.rotcennoc.verifier.runner.ForgeClientRunner;
import io.github.lijiahua1024.rotcennoc.verifier.runner.ForgeServerRunner;
import io.github.lijiahua1024.rotcennoc.verifier.setup.ForgeEnvSetup;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

/**
 * Manages a resident Forge 47.4.32 verifier daemon (persistent across CLI invocations or scoped
 * to a batch run) and exchanges JSON-line RPC commands over 127.0.0.1.
 */
public final class DaemonClient {
    private static final Gson COMPACT = new GsonBuilder().disableHtmlEscaping().create();
    private static final Gson PRETTY = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
    private static final SecureRandom RNG = new SecureRandom();

    public record DaemonState(
            int port,
            long pid,
            String token,
            String jarFingerprint,
            String workDir,
            String logFile,
            long startedAtEpochMs
    ) {
    }

    private final DaemonState state;
    private final Path stateFile;
    private final Process ownedProcess;

    private DaemonClient(DaemonState state, Path stateFile, Process ownedProcess) {
        this.state = state;
        this.stateFile = stateFile;
        this.ownedProcess = ownedProcess;
    }

    public DaemonState state() {
        return state;
    }

    public static Path defaultStateFile(ForgeEnvSetup env) {
        return env.cacheDir().resolve("daemon").resolve("daemon.json");
    }

    public static Path defaultClientStateFile(ForgeEnvSetup env) {
        return env.cacheDir().resolve("daemon-client").resolve("daemon.json");
    }

    public static String computeJarFingerprint(ForgeEnvSetup env) throws IOException {
        StringBuilder sb = new StringBuilder();
        for (Path p : List.of(env.harnessModJar(), env.testModJar(), env.agentJar(), env.bootJar())) {
            if (Files.exists(p)) {
                sb.append(p.getFileName()).append('=').append(BytecodeUtils.sha256Hex(Files.readAllBytes(p))).append(';');
            }
        }
        return BytecodeUtils.sha256Hex(sb.toString().getBytes(StandardCharsets.UTF_8));
    }

    public static DaemonClient tryConnect(ForgeEnvSetup env, Path stateFile) {
        if (!Files.exists(stateFile)) {
            return null;
        }
        try {
            DaemonState st = COMPACT.fromJson(Files.readString(stateFile, StandardCharsets.UTF_8), DaemonState.class);
            if (st == null || st.port() <= 0 || st.token() == null) {
                return null;
            }
            String curFp = computeJarFingerprint(env);
            if (!curFp.equals(st.jarFingerprint())) {
                System.out.println("[Daemon] Existing daemon uses older jars; restarting cleanly.");
                stopByState(st, stateFile);
                return null;
            }
            DaemonClient client = new DaemonClient(st, stateFile, null);
            JsonObject pong = client.send(cmd("ping"));
            if (pong.has("ok") && pong.get("ok").getAsBoolean()
                    && (!pong.has("poisoned") || !pong.get("poisoned").getAsBoolean())) {
                return client;
            }
            stopByState(st, stateFile);
            return null;
        } catch (Exception e) {
            return null;
        }
    }

    public static DaemonClient connectOrStart(ForgeEnvSetup env, ForgeServerRunner runner,
                                              Path stateFile, Path daemonWorkDir, long seed,
                                              int idleTimeoutSec, boolean reuseExisting)
            throws IOException, InterruptedException {
        env.ensureForgeServerInstalled();
        env.ensureModsBuilt();

        if (reuseExisting) {
            DaemonClient existing = tryConnect(env, stateFile);
            if (existing != null) {
                return existing;
            }
        }

        byte[] tokBytes = new byte[16];
        RNG.nextBytes(tokBytes);
        String token = HexFormat.of().formatHex(tokBytes);
        Path readyFile = daemonWorkDir.resolve("ready.json");
        Path outDir = daemonWorkDir.resolve("out");
        Path logFile = daemonWorkDir.resolve("daemon.log");

        long t0 = System.nanoTime();
        System.out.println("[Daemon] Starting resident Forge 47.4.32 server at " + daemonWorkDir + " ...");
        Process proc = runner.startDaemonProcess(daemonWorkDir, outDir, seed, readyFile, token, idleTimeoutSec, logFile);

        long deadline = System.currentTimeMillis() + 180_000L;
        while (System.currentTimeMillis() < deadline) {
            if (!proc.isAlive()) {
                String tail = readTail(logFile, 4000);
                throw new IllegalStateException("Resident Forge daemon exited early (code=" + proc.exitValue()
                        + "). Log tail:\n" + tail);
            }
            if (Files.exists(readyFile)) {
                try {
                    String txt = Files.readString(readyFile, StandardCharsets.UTF_8);
                    JsonObject obj = JsonParser.parseString(txt).getAsJsonObject();
                    int port = obj.get("port").getAsInt();
                    long pid = obj.get("pid").getAsLong();
                    DaemonState st = new DaemonState(
                            port, pid, token, computeJarFingerprint(env),
                            daemonWorkDir.toAbsolutePath().toString(),
                            logFile.toAbsolutePath().toString(),
                            obj.get("startedAtEpochMs").getAsLong());
                    if (stateFile != null) {
                        Files.createDirectories(stateFile.getParent());
                        Files.writeString(stateFile, PRETTY.toJson(st), StandardCharsets.UTF_8);
                    }
                    DaemonClient client = new DaemonClient(st, stateFile, proc);
                    JsonObject pong = client.send(cmd("ping"));
                    if (pong.has("ok") && pong.get("ok").getAsBoolean()) {
                        double bootSec = (System.nanoTime() - t0) / 1_000_000_000.0;
                        System.out.printf(java.util.Locale.ROOT,
                                "[Daemon] Ready on 127.0.0.1:%d (pid=%d, boot=%.2fs)%n", port, pid, bootSec);
                        return client;
                    }
                } catch (Exception ignored) {
                    // Ready file still flushing or socket binding; retry briefly.
                }
            }
            Thread.sleep(200);
        }
        proc.destroyForcibly();
        throw new IllegalStateException("Timed out waiting for Forge daemon ready file " + readyFile
                + "\nLog tail:\n" + readTail(logFile, 4000));
    }

    public static DaemonClient connectOrStartClient(ForgeEnvSetup env, ForgeClientRunner runner,
                                                    Path stateFile, Path daemonWorkDir, long seed,
                                                    int idleTimeoutSec, boolean reuseExisting)
            throws IOException, InterruptedException {
        env.ensureForgeServerInstalled();
        env.ensureForgeClientInstalled();
        env.ensureModsBuilt();

        if (reuseExisting) {
            DaemonClient existing = tryConnect(env, stateFile);
            if (existing != null) {
                return existing;
            }
        }

        byte[] tokBytes = new byte[16];
        RNG.nextBytes(tokBytes);
        String token = HexFormat.of().formatHex(tokBytes);
        Path readyFile = daemonWorkDir.resolve("ready.json");
        Path outDir = daemonWorkDir.resolve("out");
        Path logFile = daemonWorkDir.resolve("daemon-client.log");

        long t0 = System.nanoTime();
        System.out.println("[ClientDaemon] Starting resident Forge 47.4.32 client at " + daemonWorkDir + " ...");
        Process proc = runner.startDaemonProcess(daemonWorkDir, outDir, seed, readyFile, token, idleTimeoutSec, logFile);

        long deadline = System.currentTimeMillis() + 240_000L;
        while (System.currentTimeMillis() < deadline) {
            if (!proc.isAlive()) {
                String tail = readTail(logFile, 4000);
                throw new IllegalStateException("Resident Forge client daemon exited early (code=" + proc.exitValue()
                        + "). Log tail:\n" + tail);
            }
            if (Files.exists(readyFile)) {
                try {
                    String txt = Files.readString(readyFile, StandardCharsets.UTF_8);
                    JsonObject obj = JsonParser.parseString(txt).getAsJsonObject();
                    int port = obj.get("port").getAsInt();
                    long pid = obj.get("pid").getAsLong();
                    DaemonState st = new DaemonState(
                            port, pid, token, computeJarFingerprint(env),
                            daemonWorkDir.toAbsolutePath().toString(),
                            logFile.toAbsolutePath().toString(),
                            obj.get("startedAtEpochMs").getAsLong());
                    if (stateFile != null) {
                        Files.createDirectories(stateFile.getParent());
                        Files.writeString(stateFile, PRETTY.toJson(st), StandardCharsets.UTF_8);
                    }
                    DaemonClient client = new DaemonClient(st, stateFile, proc);
                    JsonObject pong = client.send(cmd("ping"));
                    if (pong.has("ok") && pong.get("ok").getAsBoolean()) {
                        double bootSec = (System.nanoTime() - t0) / 1_000_000_000.0;
                        System.out.printf(java.util.Locale.ROOT,
                                "[ClientDaemon] Ready on 127.0.0.1:%d (pid=%d, boot=%.2fs)%n", port, pid, bootSec);
                        return client;
                    }
                } catch (Exception ignored) {
                }
            }
            Thread.sleep(200);
        }
        proc.descendants().forEach(ProcessHandle::destroyForcibly);
        proc.destroyForcibly();
        throw new IllegalStateException("Timed out waiting for Forge client daemon ready file " + readyFile
                + "\nLog tail:\n" + readTail(logFile, 4000));
    }

    public static boolean stop(Path stateFile) {
        if (!Files.exists(stateFile)) {
            return false;
        }
        try {
            DaemonState st = COMPACT.fromJson(Files.readString(stateFile, StandardCharsets.UTF_8), DaemonState.class);
            if (st != null) {
                stopByState(st, stateFile);
                return true;
            }
        } catch (Exception ignored) {
        }
        try {
            Files.deleteIfExists(stateFile);
        } catch (IOException ignored) {
        }
        return false;
    }

    private static void stopByState(DaemonState st, Path stateFile) {
        try {
            DaemonClient client = new DaemonClient(st, stateFile, null);
            client.send(cmd("shutdown"));
        } catch (Exception ignored) {
        }
        ProcessHandle.of(st.pid()).ifPresent(ph -> {
            long waitUntil = System.currentTimeMillis() + 10_000L;
            while (ph.isAlive() && System.currentTimeMillis() < waitUntil) {
                try {
                    Thread.sleep(100);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
            if (ph.isAlive()) {
                ph.destroyForcibly();
            }
        });
        if (stateFile != null) {
            try {
                Files.deleteIfExists(stateFile);
            } catch (IOException ignored) {
            }
        }
    }

    public void shutdownAndWait() {
        try {
            send(cmd("shutdown"));
        } catch (Exception ignored) {
        }
        if (ownedProcess != null) {
            try {
                if (!ownedProcess.waitFor(15, java.util.concurrent.TimeUnit.SECONDS)) {
                    ownedProcess.descendants().forEach(ProcessHandle::destroyForcibly);
                    ownedProcess.destroyForcibly();
                    ownedProcess.waitFor(5, java.util.concurrent.TimeUnit.SECONDS);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        } else {
            ProcessHandle.of(state.pid()).ifPresent(ph -> {
                long waitUntil = System.currentTimeMillis() + 10_000L;
                while (ph.isAlive() && System.currentTimeMillis() < waitUntil) {
                    try {
                        Thread.sleep(100);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                }
                if (ph.isAlive()) {
                    ph.destroyForcibly();
                }
            });
        }
        if (stateFile != null) {
            try {
                Files.deleteIfExists(stateFile);
            } catch (IOException ignored) {
            }
        }
    }

    public JsonObject ping() throws IOException {
        return send(cmd("ping"));
    }

    public JsonObject gcMemory() throws IOException {
        return send(cmd("gc_memory"));
    }

    public JsonObject profileCoverage(long seed, Path scratchDir) throws IOException {
        JsonObject req = cmd("profile_coverage");
        req.addProperty("seed", seed);
        req.addProperty("scratchDir", scratchDir.toAbsolutePath().toString());
        return send(req);
    }

    public JsonObject runClean(List<String> scenarios, long seed, String side, Path traceDir) throws IOException {
        JsonObject req = cmd("run_clean");
        req.addProperty("seed", seed);
        req.addProperty("side", side);
        req.addProperty("traceDir", traceDir.toAbsolutePath().toString());
        JsonArray arr = new JsonArray();
        scenarios.forEach(arr::add);
        req.add("scenarios", arr);
        return send(req);
    }

    public JsonObject swapAndRun(
            String id,
            String className,
            Map<String, byte[]> cleanClasses,
            Map<String, byte[]> mutatedClasses,
            List<String> explicitScenarios,
            boolean selectByCoverage,
            long seed,
            String side,
            Path mutatedTraceDir,
            Path revertTraceDir,
            boolean verifyRevertSelfCheck,
            boolean faultInjectSkipRevert,
            boolean faultInjectSkipBytecodeVerify
    ) throws IOException {
        JsonObject req = cmd("swap_and_run");
        req.addProperty("id", id);
        req.addProperty("className", className);
        req.add("cleanClasses", encodeBase64Map(cleanClasses));
        req.add("mutatedClasses", encodeBase64Map(mutatedClasses));
        if (explicitScenarios != null) {
            JsonArray arr = new JsonArray();
            explicitScenarios.forEach(arr::add);
            req.add("scenarios", arr);
        }
        req.addProperty("selectByCoverage", selectByCoverage);
        req.addProperty("seed", seed);
        req.addProperty("side", side);
        req.addProperty("mutatedTraceDir", mutatedTraceDir.toAbsolutePath().toString());
        if (revertTraceDir != null) {
            req.addProperty("revertTraceDir", revertTraceDir.toAbsolutePath().toString());
        }
        req.addProperty("verifyRevertSelfCheck", verifyRevertSelfCheck);
        req.addProperty("faultInjectSkipRevert", faultInjectSkipRevert);
        req.addProperty("faultInjectSkipBytecodeVerify", faultInjectSkipBytecodeVerify);
        return send(req);
    }

    public JsonObject send(JsonObject req) throws IOException {
        req.addProperty("token", state.token());
        try (Socket sock = new Socket()) {
            sock.connect(new InetSocketAddress("127.0.0.1", state.port()), 5_000);
            sock.setTcpNoDelay(true);
            sock.setSoTimeout(300_000);
            BufferedWriter out = new BufferedWriter(new OutputStreamWriter(sock.getOutputStream(), StandardCharsets.UTF_8));
            BufferedReader in = new BufferedReader(new InputStreamReader(sock.getInputStream(), StandardCharsets.UTF_8));
            out.write(COMPACT.toJson(req));
            out.write('\n');
            out.flush();
            String respLine = in.readLine();
            if (respLine == null) {
                throw new IOException("Daemon closed connection before sending response");
            }
            return JsonParser.parseString(respLine).getAsJsonObject();
        }
    }

    private static JsonObject cmd(String name) {
        JsonObject o = new JsonObject();
        o.addProperty("cmd", name);
        return o;
    }

    private static JsonObject encodeBase64Map(Map<String, byte[]> map) {
        JsonObject o = new JsonObject();
        Base64.Encoder enc = Base64.getEncoder();
        for (Map.Entry<String, byte[]> e : map.entrySet()) {
            o.addProperty(e.getKey(), enc.encodeToString(e.getValue()));
        }
        return o;
    }

    private static String readTail(Path file, int maxChars) {
        try {
            if (!Files.exists(file)) {
                return "<no log file>";
            }
            String s = Files.readString(file, StandardCharsets.UTF_8);
            return s.length() <= maxChars ? s : s.substring(s.length() - maxChars);
        } catch (IOException e) {
            return "<failed reading log: " + e.getMessage() + ">";
        }
    }
}
