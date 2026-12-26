package io.github.lijiahua1024.rotcennoc.verifier.runner;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.lijiahua1024.rotcennoc.verifier.setup.ForgeEnvSetup;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

/**
 * Launches isolated Forge 1.20.1-47.4.32 headless server instances (single-boot + optional reload boot)
 * across Linux and Windows, with optional mutated Forge server/universal jar overrides and
 * configurable CPU thread limit / low process priority.
 */
public final class ForgeServerRunner {
    private static final String SAVE_RELOAD_SCENARIO = "s09_block_entity_save_reload";
    private final ForgeEnvSetup env;
    private final RunOptions options;

    public record RunOptions(int maxThreads, boolean lowPriority, boolean pinAffinity) {
        public static RunOptions defaults() {
            if (ForgeEnvSetup.isCi()) {
                return new RunOptions(0, false, false);
            }
            return new RunOptions(2, true, true);
        }
    }

    public ForgeServerRunner(ForgeEnvSetup env) {
        this(env, RunOptions.defaults());
    }

    public ForgeServerRunner(ForgeEnvSetup env, RunOptions options) {
        this.env = env;
        this.options = options != null ? options : RunOptions.defaults();
    }

    public RunOptions options() {
        return options;
    }

    public record PhaseTimings(
            double prepareDirMs,
            double boot1StartupMs,
            double boot1ScenariosMs,
            double boot1ShutdownMs,
            double boot2StartupMs,
            double boot2ScenariosMs,
            double boot2ShutdownMs
    ) {
    }

    public record RunResult(
            int boot1Exit,
            int boot2Exit,
            long boot1WallMs,
            long boot2WallMs,
            Map<String, Double> scenarioMs,
            Path traceDir,
            Path boot1Log,
            Path boot2Log,
            PhaseTimings phaseTimings
    ) {
    }

    public RunResult run(Path workDir, Path traceDir, long seed, String side,
                         List<String> scenarios, Path mutatedServerJar, Path mutatedUniversalJar)
            throws IOException, InterruptedException {
        long tPrep0 = System.nanoTime();
        deleteTree(workDir);
        deleteTree(traceDir);
        Files.createDirectories(workDir);
        Files.createDirectories(traceDir);

        prepareRunDir(workDir, seed, mutatedServerJar, mutatedUniversalJar);
        double prepareDirMs = (System.nanoTime() - tPrep0) / 1_000_000.0;

        String csv = String.join(",", scenarios);
        Path boot1Log = workDir.resolve("boot1.log");
        long launch1Epoch = System.currentTimeMillis();
        long t0 = System.nanoTime();
        int exit1 = launchForge(workDir, traceDir, seed, side, "main", csv, boot1Log, List.of());
        long boot1Ms = (System.nanoTime() - t0) / 1_000_000L;
        long exit1Epoch = System.currentTimeMillis();

        Map<String, Double> timings = new LinkedHashMap<>();
        double[] boot1Split = extractBootSplit(traceDir.resolve("timings-main.json"), launch1Epoch, exit1Epoch, boot1Ms, timings);

        int exit2 = 0;
        long boot2Ms = 0L;
        double[] boot2Split = new double[]{0.0, 0.0, 0.0};
        Path boot2Log = workDir.resolve("boot2.log");
        boolean needsReload = scenarios.contains(SAVE_RELOAD_SCENARIO)
                && !Files.exists(traceDir.resolve(SAVE_RELOAD_SCENARIO + ".jsonl"))
                && Files.exists(traceDir.resolve(SAVE_RELOAD_SCENARIO + ".phase1.stage"));
        if (exit1 == 0 && needsReload) {
            long launch2Epoch = System.currentTimeMillis();
            long t1 = System.nanoTime();
            exit2 = launchForge(workDir, traceDir, seed, side, "reload", SAVE_RELOAD_SCENARIO, boot2Log, List.of());
            boot2Ms = (System.nanoTime() - t1) / 1_000_000L;
            long exit2Epoch = System.currentTimeMillis();
            boot2Split = extractBootSplit(traceDir.resolve("timings-reload.json"), launch2Epoch, exit2Epoch, boot2Ms, timings);
        }

        PhaseTimings pt = new PhaseTimings(
                prepareDirMs,
                boot1Split[0], boot1Split[1], boot1Split[2],
                boot2Split[0], boot2Split[1], boot2Split[2]
        );
        return new RunResult(exit1, exit2, boot1Ms, boot2Ms, timings, traceDir, boot1Log, boot2Log, pt);
    }

    /** Runs a single Forge boot with the verifier Java agent attached and custom phase/JVM flags. */
    public int runWithAgent(Path workDir, Path outDir, long seed, String side,
                            String phase, String scenariosCsv, Path logFile, List<String> extraJvmArgs)
            throws IOException, InterruptedException {
        deleteTree(workDir);
        Files.createDirectories(workDir);
        Files.createDirectories(outDir);
        prepareRunDir(workDir, seed, null, null);

        List<String> jvmArgs = new ArrayList<>();
        Path agentJar = env.agentJar();
        if (!Files.exists(agentJar)) {
            throw new IllegalStateException("Missing verifier agent jar at " + agentJar + "; run :verifier:agentJar");
        }
        jvmArgs.add("-javaagent:" + agentJar.toAbsolutePath());
        jvmArgs.addAll(extraJvmArgs);
        return launchForge(workDir, outDir, seed, side, phase, scenariosCsv, logFile, jvmArgs);
    }

    /**
     * Starts a detached resident Forge daemon server with the verifier Java agent attached.
     * Redirects stdin from the OS null device and stdout/stderr to {@code logFile} so the
     * background daemon does not block parent CLI processes or CI step completion.
     */
    public Process startDaemonProcess(Path workDir, Path outDir, long seed, Path readyFile,
                                      String token, int idleTimeoutSec, Path logFile)
            throws IOException, InterruptedException {
        deleteTree(workDir);
        Files.createDirectories(workDir);
        Files.createDirectories(outDir);
        if (readyFile.getParent() != null) {
            Files.createDirectories(readyFile.getParent());
        }
        Files.deleteIfExists(readyFile);
        prepareRunDir(workDir, seed, null, null);

        Path agentJar = env.agentJar();
        if (!Files.exists(agentJar)) {
            throw new IllegalStateException("Missing verifier agent jar at " + agentJar + "; run :verifier:agentJar");
        }

        List<String> cmd = new ArrayList<>();
        if (!ForgeEnvSetup.isWindows() && options.lowPriority()) {
            cmd.add("nice");
            cmd.add("-n");
            cmd.add("10");
        }
        cmd.add(env.java17Exe().toString());
        cmd.add("-Xmx1536M");
        if (options.maxThreads() > 0) {
            int mt = options.maxThreads();
            cmd.add("-XX:ActiveProcessorCount=" + mt);
            cmd.add("-XX:CICompilerCount=" + Math.max(2, mt));
            cmd.add("-XX:ParallelGCThreads=" + mt);
            cmd.add("-XX:ConcGCThreads=" + Math.max(1, mt / 2));
        }
        cmd.add("-Dfile.encoding=UTF-8");
        cmd.add("-javaagent:" + agentJar.toAbsolutePath());
        cmd.add("-Drotcennoc.verifier.out=" + outDir.toAbsolutePath());
        cmd.add("-Drotcennoc.verifier.side=forge-server");
        cmd.add("-Drotcennoc.verifier.seed=" + seed);
        cmd.add("-Drotcennoc.verifier.phase=daemon");
        cmd.add("-Drotcennoc.verifier.scenarios=all");
        cmd.add("-Drotcennoc.verifier.daemon.port=0");
        cmd.add("-Drotcennoc.verifier.daemon.token=" + token);
        cmd.add("-Drotcennoc.verifier.daemon.readyFile=" + readyFile.toAbsolutePath());
        cmd.add("-Drotcennoc.verifier.daemon.idleTimeoutSec=" + idleTimeoutSec);
        cmd.add("-Drotcennoc.verifier.daemon.forgeServerJar=" + env.forgeServerJar().toAbsolutePath());
        cmd.add("-Drotcennoc.verifier.daemon.forgeUniversalJar=" + env.forgeUniversalJar().toAbsolutePath());
        cmd.add("-Drotcennoc.verifier.daemon.userdevJar=" + env.userdevJar().toAbsolutePath());
        String argsFile = ForgeEnvSetup.isWindows() ? "win_args.txt" : "unix_args.txt";
        cmd.add("@libraries/net/minecraftforge/forge/" + ForgeEnvSetup.FORGE_FULL + "/" + argsFile);
        cmd.add("--nogui");

        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.directory(workDir.toFile());
        pb.redirectInput(ProcessBuilder.Redirect.from(new java.io.File(ForgeEnvSetup.isWindows() ? "NUL" : "/dev/null")));
        pb.redirectErrorStream(true);
        pb.redirectOutput(logFile.toFile());
        Process proc = pb.start();

        if (ForgeEnvSetup.isWindows() && (options.lowPriority() || (options.pinAffinity() && options.maxThreads() > 0))) {
            applyWindowsProcessLimits(proc.pid(), options.lowPriority(),
                    options.pinAffinity() ? options.maxThreads() : 0);
        }
        return proc;
    }

    private void prepareRunDir(Path workDir, long seed, Path mutatedServerJar, Path mutatedUniversalJar)
            throws IOException, InterruptedException {
        Files.writeString(workDir.resolve("eula.txt"), "eula=true\n", StandardCharsets.US_ASCII);
        String props = "level-type=minecraft\\:flat\n"
                + "level-seed=" + seed + "\n"
                + "online-mode=false\n"
                + "spawn-protection=0\n"
                + "max-tick-time=-1\n"
                + "server-port=0\n"
                + "spawn-monsters=false\n"
                + "spawn-animals=false\n"
                + "spawn-npcs=false\n"
                + "enable-rcon=false\n"
                + "enable-query=false\n"
                + "sync-chunk-writes=true\n";
        Files.writeString(workDir.resolve("server.properties"), props, StandardCharsets.US_ASCII);

        Path modsDir = workDir.resolve("mods");
        Files.createDirectories(modsDir);
        Files.copy(env.testModJar(), modsDir.resolve(env.testModJar().getFileName()), StandardCopyOption.REPLACE_EXISTING);
        Files.copy(env.harnessModJar(), modsDir.resolve(env.harnessModJar().getFileName()), StandardCopyOption.REPLACE_EXISTING);

        Path srcLibs = env.forgeServerDir().resolve("libraries");
        Path dstLibs = workDir.resolve("libraries");
        if (mutatedServerJar == null && mutatedUniversalJar == null) {
            createDirLink(dstLibs, srcLibs);
        } else {
            createOverlayLibraries(srcLibs, dstLibs, mutatedServerJar, mutatedUniversalJar);
        }
    }

    private void createOverlayLibraries(Path srcLibs, Path dstLibs, Path mutatedServerJar, Path mutatedUniversalJar)
            throws IOException, InterruptedException {
        Files.createDirectories(dstLibs);
        linkSiblingsExcept(srcLibs, dstLibs, "net");

        Path srcNet = srcLibs.resolve("net");
        Path dstNet = dstLibs.resolve("net");
        Files.createDirectories(dstNet);
        linkSiblingsExcept(srcNet, dstNet, "minecraftforge");

        Path srcMf = srcNet.resolve("minecraftforge");
        Path dstMf = dstNet.resolve("minecraftforge");
        Files.createDirectories(dstMf);
        linkSiblingsExcept(srcMf, dstMf, "forge");

        Path srcForge = srcMf.resolve("forge").resolve(ForgeEnvSetup.FORGE_FULL);
        Path dstForge = dstMf.resolve("forge").resolve(ForgeEnvSetup.FORGE_FULL);
        Files.createDirectories(dstForge);
        try (Stream<Path> files = Files.list(srcForge)) {
            for (Path f : files.toList()) {
                String name = f.getFileName().toString();
                Path target = dstForge.resolve(name);
                if (mutatedServerJar != null && name.equals("forge-" + ForgeEnvSetup.FORGE_FULL + "-server.jar")) {
                    Files.copy(mutatedServerJar, target, StandardCopyOption.REPLACE_EXISTING);
                } else if (mutatedUniversalJar != null && name.equals("forge-" + ForgeEnvSetup.FORGE_FULL + "-universal.jar")) {
                    Files.copy(mutatedUniversalJar, target, StandardCopyOption.REPLACE_EXISTING);
                } else {
                    Files.copy(f, target, StandardCopyOption.REPLACE_EXISTING);
                }
            }
        }
    }

    private static void linkSiblingsExcept(Path srcDir, Path dstDir, String excludeName)
            throws IOException, InterruptedException {
        try (Stream<Path> children = Files.list(srcDir)) {
            for (Path child : children.toList()) {
                String name = child.getFileName().toString();
                if (name.equals(excludeName)) {
                    continue;
                }
                if (Files.isDirectory(child)) {
                    createDirLink(dstDir.resolve(name), child);
                } else {
                    Files.copy(child, dstDir.resolve(name), StandardCopyOption.REPLACE_EXISTING);
                }
            }
        }
    }

    private static void createDirLink(Path link, Path target) throws IOException, InterruptedException {
        Path absTarget = target.toAbsolutePath().normalize();
        if (ForgeEnvSetup.isWindows()) {
            ProcessBuilder pb = new ProcessBuilder("cmd", "/c", "mklink", "/J", link.toString(), absTarget.toString());
            pb.redirectErrorStream(true);
            Process p = pb.start();
            String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            int rc = p.waitFor();
            if (rc != 0) {
                throw new IOException("mklink /J failed (" + rc + "): " + out);
            }
        } else {
            Files.createSymbolicLink(link, absTarget);
        }
    }

    private int launchForge(Path workDir, Path traceDir, long seed, String side,
                            String phase, String scenariosCsv, Path logFile, List<String> extraJvmArgs)
            throws IOException, InterruptedException {
        List<String> cmd = new ArrayList<>();
        if (!ForgeEnvSetup.isWindows() && options.lowPriority()) {
            cmd.add("nice");
            cmd.add("-n");
            cmd.add("10");
        }
        cmd.add(env.java17Exe().toString());
        cmd.add("-Xmx1536M");
        if (options.maxThreads() > 0) {
            int mt = options.maxThreads();
            cmd.add("-XX:ActiveProcessorCount=" + mt);
            cmd.add("-XX:CICompilerCount=" + Math.max(2, mt));
            cmd.add("-XX:ParallelGCThreads=" + mt);
            cmd.add("-XX:ConcGCThreads=" + Math.max(1, mt / 2));
        }
        cmd.add("-Dfile.encoding=UTF-8");
        cmd.addAll(extraJvmArgs);
        cmd.add("-Drotcennoc.verifier.out=" + traceDir.toAbsolutePath());
        cmd.add("-Drotcennoc.verifier.side=" + side);
        cmd.add("-Drotcennoc.verifier.seed=" + seed);
        cmd.add("-Drotcennoc.verifier.phase=" + phase);
        cmd.add("-Drotcennoc.verifier.scenarios=" + scenariosCsv);
        String argsFile = ForgeEnvSetup.isWindows() ? "win_args.txt" : "unix_args.txt";
        cmd.add("@libraries/net/minecraftforge/forge/" + ForgeEnvSetup.FORGE_FULL + "/" + argsFile);
        cmd.add("--nogui");

        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.directory(workDir.toFile());
        pb.redirectErrorStream(true);
        pb.redirectOutput(logFile.toFile());
        Process proc = pb.start();

        if (ForgeEnvSetup.isWindows() && (options.lowPriority() || (options.pinAffinity() && options.maxThreads() > 0))) {
            applyWindowsProcessLimits(proc.pid(), options.lowPriority(),
                    options.pinAffinity() ? options.maxThreads() : 0);
        }

        boolean finished = proc.waitFor(180, TimeUnit.SECONDS);
        if (!finished) {
            proc.destroyForcibly();
            proc.waitFor(10, TimeUnit.SECONDS);
            return -1;
        }
        return proc.exitValue();
    }

    private static void applyWindowsProcessLimits(long pid, boolean lowPriority, int pinThreads) {
        StringBuilder script = new StringBuilder();
        script.append("$p = Get-Process -Id ").append(pid).append(" -ErrorAction SilentlyContinue; ");
        script.append("if ($p) { ");
        if (lowPriority) {
            script.append("$p.PriorityClass = 'BelowNormal'; ");
        }
        if (pinThreads > 0 && pinThreads < 63) {
            long mask = (1L << pinThreads) - 1L;
            script.append("$p.ProcessorAffinity = [IntPtr]").append(mask).append("; ");
        }
        script.append("}");
        try {
            Process helper = new ProcessBuilder("powershell", "-NoProfile", "-NonInteractive", "-Command", script.toString())
                    .redirectErrorStream(true)
                    .start();
            helper.waitFor(5, TimeUnit.SECONDS);
        } catch (Exception ignored) {
            // Best-effort OS-level cap; JVM -XX:ActiveProcessorCount still enforces internal thread cap.
        }
    }

    private static double[] extractBootSplit(Path timingFile, long launchEpochMs, long exitEpochMs,
                                             long wallMs, Map<String, Double> out) throws IOException {
        if (!Files.exists(timingFile)) {
            return new double[]{wallMs, 0.0, 0.0};
        }
        JsonObject root = JsonParser.parseString(Files.readString(timingFile, StandardCharsets.UTF_8)).getAsJsonObject();
        double scenSum = 0.0;
        if (root.has("scenariosMs") && root.get("scenariosMs").isJsonObject()) {
            for (Map.Entry<String, JsonElement> e : root.getAsJsonObject("scenariosMs").entrySet()) {
                double v = e.getValue().getAsDouble();
                out.merge(e.getKey(), v, Double::sum);
                scenSum += v;
            }
        }
        if (root.has("scenariosStartEpochMs") && root.has("scenariosEndEpochMs")) {
            long sStart = root.get("scenariosStartEpochMs").getAsLong();
            long sEnd = root.get("scenariosEndEpochMs").getAsLong();
            double startupMs = Math.max(0.0, sStart - launchEpochMs);
            double scenariosMs = root.has("totalScenariosMs") ? root.get("totalScenariosMs").getAsDouble()
                    : Math.max(0.0, sEnd - sStart);
            double shutdownMs = Math.max(0.0, exitEpochMs - sEnd);
            return new double[]{startupMs, scenariosMs, shutdownMs};
        }
        return new double[]{Math.max(0.0, wallMs - scenSum), scenSum, 0.0};
    }

    /** Safely deletes a directory tree without following symlinks or Windows NTFS directory junctions. */
    public static void deleteTree(Path root) throws IOException {
        if (!Files.exists(root) && !Files.isSymbolicLink(root)) {
            return;
        }
        deleteTreeRecursive(root);
    }

    private static void deleteTreeRecursive(Path path) throws IOException {
        if (Files.isSymbolicLink(path) || (ForgeEnvSetup.isWindows() && isWindowsJunction(path))) {
            Files.deleteIfExists(path);
            return;
        }
        if (Files.isDirectory(path)) {
            List<Path> children;
            try (Stream<Path> s = Files.list(path)) {
                children = s.sorted(Comparator.reverseOrder()).toList();
            }
            for (Path child : children) {
                deleteTreeRecursive(child);
            }
        }
        Files.deleteIfExists(path);
    }

    private static boolean isWindowsJunction(Path path) {
        try {
            if (Files.isDirectory(path)) {
                Path abs = path.toAbsolutePath().normalize();
                Path real = path.toRealPath();
                return !abs.equals(real);
            }
            return false;
        } catch (IOException e) {
            return false;
        }
    }
}
