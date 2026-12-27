package io.github.lijiahua1024.rotcennoc.verifier.runner;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.lijiahua1024.rotcennoc.verifier.setup.ForgeEnvSetup;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

/**
 * Launches isolated real Forge 1.20.1-47.4.32 client instances under software rendering
 * (Xvfb + Mesa llvmpipe on Linux, fixed 640x360 resolution and deterministic options.txt),
 * with optional mutated client/universal jar overlay and VerifierAgent support for resident daemon mode.
 */
public final class ForgeClientRunner {
    public static final int DEFAULT_WIDTH = 640;
    public static final int DEFAULT_HEIGHT = 360;

    private final ForgeEnvSetup env;
    private final ForgeServerRunner.RunOptions options;

    public ForgeClientRunner(ForgeEnvSetup env) {
        this(env, ForgeServerRunner.RunOptions.defaults());
    }

    public ForgeClientRunner(ForgeEnvSetup env, ForgeServerRunner.RunOptions options) {
        this.env = env;
        this.options = options != null ? options : ForgeServerRunner.RunOptions.defaults();
    }

    public record ClientRunResult(
            int exitCode,
            long wallMs,
            double prepareDirMs,
            double startupMs,
            double scenariosMs,
            double shutdownMs,
            Map<String, Double> scenarioMs,
            Path traceDir,
            Path logFile
    ) {
    }

    public ClientRunResult run(Path workDir, Path traceDir, long seed, String side,
                               String phase, List<String> scenarios,
                               Path mutatedClientJar, Path mutatedUniversalJar,
                               List<String> extraJvmArgs) throws IOException, InterruptedException {
        long tPrep0 = System.nanoTime();
        ForgeServerRunner.deleteTree(workDir);
        ForgeServerRunner.deleteTree(traceDir);
        Files.createDirectories(workDir);
        Files.createDirectories(traceDir);

        Path effectiveLibsDir = prepareRunDir(workDir, mutatedClientJar, mutatedUniversalJar);
        double prepareDirMs = (System.nanoTime() - tPrep0) / 1_000_000.0;

        String csv = String.join(",", scenarios);
        Path logFile = workDir.resolve("client-" + phase + ".log");
        long launchEpoch = System.currentTimeMillis();
        long t0 = System.nanoTime();
        int exit = launchClient(workDir, effectiveLibsDir, traceDir, seed, side, phase, csv, logFile, extraJvmArgs);
        long wallMs = (System.nanoTime() - t0) / 1_000_000L;
        long exitEpoch = System.currentTimeMillis();

        Map<String, Double> timings = new LinkedHashMap<>();
        double[] split = extractSplit(traceDir.resolve("client-timings-" + phase + ".json"),
                launchEpoch, exitEpoch, wallMs, timings);

        return new ClientRunResult(
                exit, wallMs, prepareDirMs, split[0], split[1], split[2], timings, traceDir, logFile);
    }

    public ClientRunResult runWithAgent(Path workDir, Path traceDir, long seed, String side,
                                        String phase, List<String> scenarios, List<String> extraJvmArgs)
            throws IOException, InterruptedException {
        Path agentJar = env.agentJar();
        if (!Files.exists(agentJar)) {
            throw new IllegalStateException("Missing verifier agent jar at " + agentJar + "; run :verifier:agentJar");
        }
        List<String> jvm = new ArrayList<>();
        jvm.add("-javaagent:" + agentJar.toAbsolutePath());
        if (extraJvmArgs != null) {
            jvm.addAll(extraJvmArgs);
        }
        return run(workDir, traceDir, seed, side, phase, scenarios, null, null, jvm);
    }

    /**
     * Starts a detached resident Forge 47.4.32 client daemon with {@code VerifierAgent} attached.
     */
    public Process startDaemonProcess(Path workDir, Path outDir, long seed, Path readyFile,
                                      String token, int idleTimeoutSec, Path logFile)
            throws IOException, InterruptedException {
        ForgeServerRunner.deleteTree(workDir);
        Files.createDirectories(workDir);
        Files.createDirectories(outDir);
        if (readyFile.getParent() != null) {
            Files.createDirectories(readyFile.getParent());
        }
        Files.deleteIfExists(readyFile);
        Path effectiveLibsDir = prepareRunDir(workDir, null, null);

        Path agentJar = env.agentJar();
        if (!Files.exists(agentJar)) {
            throw new IllegalStateException("Missing verifier agent jar at " + agentJar + "; run :verifier:agentJar");
        }

        List<String> extra = List.of(
                "-javaagent:" + agentJar.toAbsolutePath(),
                "-Drotcennoc.verifier.client.daemon.port=0",
                "-Drotcennoc.verifier.client.daemon.token=" + token,
                "-Drotcennoc.verifier.client.daemon.readyFile=" + readyFile.toAbsolutePath(),
                "-Drotcennoc.verifier.client.daemon.idleTimeoutSec=" + idleTimeoutSec,
                "-Drotcennoc.verifier.client.daemon.forgeClientJar=" + env.forgeClientJar().toAbsolutePath(),
                "-Drotcennoc.verifier.client.daemon.forgeUniversalJar=" + env.forgeClientUniversalJar().toAbsolutePath(),
                "-Drotcennoc.verifier.client.daemon.userdevJar=" + env.userdevJar().toAbsolutePath()
        );
        List<String> cmd = buildCommand(workDir, effectiveLibsDir, outDir, seed, "forge-client",
                "daemon", "all", extra);

        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.directory(workDir.toFile());
        configureSoftwareRenderEnv(pb.environment());
        pb.redirectInput(ProcessBuilder.Redirect.from(new File(ForgeEnvSetup.isWindows() ? "NUL" : "/dev/null")));
        pb.redirectErrorStream(true);
        pb.redirectOutput(logFile.toFile());
        return pb.start();
    }

    private Path prepareRunDir(Path workDir, Path mutatedClientJar, Path mutatedUniversalJar)
            throws IOException, InterruptedException {
        Path cfgDir = workDir.resolve("config");
        Files.createDirectories(cfgDir);
        // Disable Forge's early GLFW splash window so ModLauncher goes straight to Minecraft.<init>
        Files.writeString(cfgDir.resolve("fml.toml"), "earlyWindowControl = false\n", StandardCharsets.UTF_8);

        Files.writeString(workDir.resolve("options.txt"), deterministicOptionsTxt(), StandardCharsets.UTF_8);

        Path modsDir = workDir.resolve("mods");
        Files.createDirectories(modsDir);
        Files.copy(env.testModJar(), modsDir.resolve(env.testModJar().getFileName()), StandardCopyOption.REPLACE_EXISTING);
        Files.copy(env.harnessModJar(), modsDir.resolve(env.harnessModJar().getFileName()), StandardCopyOption.REPLACE_EXISTING);

        Path srcLibs = env.forgeClientDir().resolve("libraries").toAbsolutePath().normalize();
        if (mutatedClientJar == null && mutatedUniversalJar == null) {
            return srcLibs;
        }
        Path dstLibs = workDir.resolve("libraries").toAbsolutePath().normalize();
        createOverlayLibraries(srcLibs, dstLibs, mutatedClientJar, mutatedUniversalJar);
        return dstLibs;
    }

    private void createOverlayLibraries(Path srcLibs, Path dstLibs, Path mutatedClientJar, Path mutatedUniversalJar)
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
                if (mutatedClientJar != null && name.equals("forge-" + ForgeEnvSetup.FORGE_FULL + "-client.jar")) {
                    Files.copy(mutatedClientJar, target, StandardCopyOption.REPLACE_EXISTING);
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

    private int launchClient(Path workDir, Path effectiveLibsDir, Path traceDir, long seed, String side,
                             String phase, String scenariosCsv, Path logFile, List<String> extraJvmArgs)
            throws IOException, InterruptedException {
        List<String> cmd = buildCommand(workDir, effectiveLibsDir, traceDir, seed, side, phase, scenariosCsv, extraJvmArgs);
        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.directory(workDir.toFile());
        configureSoftwareRenderEnv(pb.environment());
        pb.redirectErrorStream(true);
        pb.redirectOutput(logFile.toFile());
        Process proc = pb.start();

        boolean finished = proc.waitFor(240, TimeUnit.SECONDS);
        if (!finished) {
            proc.descendants().forEach(ProcessHandle::destroyForcibly);
            proc.destroyForcibly();
            proc.waitFor(10, TimeUnit.SECONDS);
            return -1;
        }
        return proc.exitValue();
    }

    private List<String> buildCommand(Path workDir, Path effectiveLibsDir, Path traceDir, long seed, String side,
                                      String phase, String scenariosCsv, List<String> extraJvmArgs) throws IOException {
        ForgeEnvSetup.ClientLaunchMeta meta = env.loadClientLaunchMeta();
        Path origForgeLibs = Path.of(meta.forgeLibrariesDir()).toAbsolutePath().normalize();

        Set<String> cpSet = new LinkedHashSet<>();
        for (String raw : meta.forgeLibs()) {
            Path p = Path.of(raw).toAbsolutePath().normalize();
            if (p.startsWith(origForgeLibs)) {
                p = effectiveLibsDir.resolve(origForgeLibs.relativize(p));
            }
            if (Files.exists(p)) {
                cpSet.add(p.toString());
            }
        }
        for (String raw : meta.mcLibs()) {
            Path p = Path.of(raw).toAbsolutePath().normalize();
            if (Files.exists(p)) {
                cpSet.add(p.toString());
            }
        }
        String cpStr = String.join(File.pathSeparator, cpSet);
        String verName = ForgeEnvSetup.MC_VERSION + "-forge-" + ForgeEnvSetup.FORGE_VERSION;

        List<String> cmd = new ArrayList<>();
        if (!ForgeEnvSetup.isWindows() && "linux".equals(ForgeEnvSetup.mojangOsName())) {
            String display = System.getenv("DISPLAY");
            if (display == null || display.isBlank()) {
                cmd.add("xvfb-run");
                cmd.add("-a");
                cmd.add("-s");
                cmd.add("-screen 0 " + DEFAULT_WIDTH + "x" + DEFAULT_HEIGHT + "x24");
            }
        }
        cmd.add(env.java17Exe().toString());
        cmd.add("-Xmx2048M");
        if (options.maxThreads() > 0) {
            int mt = options.maxThreads();
            cmd.add("-XX:ActiveProcessorCount=" + mt);
            cmd.add("-XX:CICompilerCount=" + Math.max(2, mt));
            cmd.add("-XX:ParallelGCThreads=" + mt);
            cmd.add("-XX:ConcGCThreads=" + Math.max(1, mt / 2));
        }
        cmd.add("-Dfile.encoding=UTF-8");
        cmd.add("-Djava.library.path=" + meta.nativesDir());
        cmd.add("-Drotcennoc.verifier.client.out=" + traceDir.toAbsolutePath());
        cmd.add("-Drotcennoc.verifier.client.side=" + side);
        cmd.add("-Drotcennoc.verifier.client.seed=" + seed);
        cmd.add("-Drotcennoc.verifier.client.phase=" + phase);
        cmd.add("-Drotcennoc.verifier.client.scenarios=" + scenariosCsv);
        if (extraJvmArgs != null) {
            cmd.addAll(extraJvmArgs);
        }

        for (String raw : meta.jvmArgs()) {
            String expanded = raw
                    .replace("${library_directory}", effectiveLibsDir.toAbsolutePath().toString())
                    .replace("${classpath_separator}", File.pathSeparator)
                    .replace("${version_name}", verName)
                    .replace("${natives_directory}", meta.nativesDir())
                    .replace("${classpath}", cpStr);
            cmd.add(expanded);
        }

        cmd.add("-cp");
        cmd.add(cpStr);
        cmd.add(meta.mainClass());
        cmd.addAll(meta.gameArgs());
        cmd.add("--username");
        cmd.add("VerifierClient");
        cmd.add("--version");
        cmd.add(verName);
        cmd.add("--gameDir");
        cmd.add(workDir.toAbsolutePath().toString());
        cmd.add("--assetsDir");
        cmd.add(meta.assetsDir());
        cmd.add("--assetIndex");
        cmd.add(meta.assetIndex());
        cmd.add("--uuid");
        cmd.add("00000000000030009000000000000002");
        cmd.add("--accessToken");
        cmd.add("0");
        cmd.add("--userType");
        cmd.add("legacy");
        cmd.add("--versionType");
        cmd.add("release");
        cmd.add("--width");
        cmd.add(Integer.toString(DEFAULT_WIDTH));
        cmd.add("--height");
        cmd.add(Integer.toString(DEFAULT_HEIGHT));
        return cmd;
    }

    private static void configureSoftwareRenderEnv(Map<String, String> envMap) {
        if ("linux".equals(ForgeEnvSetup.mojangOsName())) {
            envMap.put("LIBGL_ALWAYS_SOFTWARE", "1");
            envMap.put("GALLIUM_DRIVER", "llvmpipe");
            envMap.put("MESA_GL_VERSION_OVERRIDE", "3.3");
            envMap.put("LP_NUM_THREADS", "1");
            envMap.put("ALSOFT_DRIVERS", "null");
        }
    }

    private static String deterministicOptionsTxt() {
        return """
                version:3465
                autoJump:false
                operatorItemsTab:false
                autoSuggestions:false
                chatColors:true
                chatLinks:true
                chatLinksPrompt:true
                enableVsync:false
                entityShadows:false
                forceUnicodeFont:false
                discrete_mouse_scroll:false
                invertYMouse:false
                realmsNotifications:false
                reducedDebugInfo:false
                showSubtitles:false
                directionalAudio:false
                touchscreen:false
                fullscreen:false
                bobView:false
                toggleCrouch:false
                toggleSprint:false
                darkMojangStudiosBackground:false
                hideLightningFlash:false
                mouseSensitivity:0.5
                fov:0.0
                screenEffectScale:1.0
                fovEffectScale:1.0
                darknessEffectScale:1.0
                glintSpeed:0.0
                glintStrength:0.75
                damageTiltStrength:0.0
                gamma:0.5
                renderDistance:2
                simulationDistance:5
                entityDistanceScaling:1.0
                guiScale:2
                particles:0
                maxFps:60
                graphicsMode:0
                ao:false
                prioritizeChunkUpdates:0
                biomeBlendRadius:0
                renderClouds:"false"
                resourcePacks:["vanilla"]
                incompatibleResourcePacks:[]
                lastServer:
                lang:en_us
                soundDevice:""
                chatVisibility:0
                chatOpacity:1.0
                chatLineSpacing:0.0
                textBackgroundOpacity:0.5
                backgroundForChatOnly:true
                hideServerAddress:false
                advancedItemTooltips:false
                pauseOnLostFocus:false
                overrideWidth:640
                overrideHeight:360
                chatHeightFocused:1.0
                chatDelay:0.0
                chatHeightUnfocused:0.44366195797920227
                chatScale:1.0
                chatWidth:1.0
                notificationDisplayTime:1.0
                mipmapLevels:0
                useNativeTransport:true
                mainHand:"right"
                attackIndicator:1
                narrator:0
                tutorialStep:none
                mouseWheelSensitivity:1.0
                rawMouseInput:false
                glDebugVerbosity:1
                skipMultiplayerWarning:true
                skipRealms32bitWarning:true
                hideMatchedNames:true
                joinedFirstServer:true
                hideBundleTutorial:true
                syncChunkWrites:true
                showAutosaveIndicator:false
                allowServerListing:false
                onlyShowSecureChat:false
                panoramaScrollSpeed:0.0
                telemetryOptInExtra:false
                onboardAccessibility:false
                soundCategory_master:0.5
                """;
    }

    private static double[] extractSplit(Path timingFile, long launchEpochMs, long exitEpochMs,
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
}
