package io.github.lijiahua1024.rotcennoc.verifier.setup;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/**
 * Self-contained, cross-platform (Linux & Windows) setup for the Forge 1.20.1-47.4.32 verifier environment.
 * Resolves JDK 17 from JAVA_HOME (verifying major version 17 per D2), downloads Forge installer and userdev
 * into verifier/.cache/, installs the Forge server into verifier/.cache/forge-server/, and builds testmods + harness.
 */
public final class ForgeEnvSetup {
    public static final String MC_VERSION = "1.20.1";
    public static final String FORGE_VERSION = "47.4.32";
    public static final String MCP_VERSION = "20230612.114412";
    public static final String FORGE_FULL = MC_VERSION + "-" + FORGE_VERSION;

    private static final String FORGE_MAVEN = "https://maven.minecraftforge.net/net/minecraftforge/forge/" + FORGE_FULL + "/";
    private static final Pattern VERSION_17_PATTERN = Pattern.compile(
            "(?:version\\s+\"17(?:[.\\-+_\"]|$)|openjdk\\s+17(?:[.\\-+_\\s]|$))", Pattern.CASE_INSENSITIVE);

    private final Path repoRoot;
    private final Path cacheDir;
    private final Path downloadsDir;
    private final Path forgeServerDir;
    private final Path java17Home;

    public ForgeEnvSetup(Path repoRoot) {
        this.repoRoot = repoRoot.toAbsolutePath().normalize();
        this.cacheDir = this.repoRoot.resolve("verifier").resolve(".cache");
        this.downloadsDir = this.cacheDir.resolve("downloads");
        this.forgeServerDir = this.cacheDir.resolve("forge-server");
        this.java17Home = resolveJava17Home();
    }

    public static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
    }

    public static boolean isCi() {
        return "true".equalsIgnoreCase(System.getenv("CI"))
                || "true".equalsIgnoreCase(System.getenv("GITHUB_ACTIONS"));
    }

    public static String exeName(String base) {
        return isWindows() ? base + ".exe" : base;
    }

    /**
     * Resolves JDK 17 from JAVA_HOME and verifies it is Java 17 (D2).
     * Falls back to current JVM java.home only if JAVA_HOME is unset AND current JVM is JDK 17.
     */
    public static Path resolveJava17Home() {
        String envJavaHome = System.getenv("JAVA_HOME");
        if (envJavaHome != null && !envJavaHome.isBlank()) {
            Path home = Path.of(envJavaHome.trim()).toAbsolutePath().normalize();
            verifyJdk17(home, "JAVA_HOME");
            return home;
        }
        String currentHome = System.getProperty("java.home");
        if (currentHome != null && !currentHome.isBlank() && Runtime.version().feature() == 17) {
            Path home = Path.of(currentHome).toAbsolutePath().normalize();
            if (Files.exists(home.resolve("bin").resolve(exeName("javac")))) {
                return home;
            }
        }
        throw new IllegalStateException(
                "JAVA_HOME is not set (and current JVM is Java " + Runtime.version().feature()
                        + "). Set JAVA_HOME to a JDK 17 installation (D2).");
    }

    private static void verifyJdk17(Path home, String sourceName) {
        Path javaExe = home.resolve("bin").resolve(exeName("java"));
        Path javacExe = home.resolve("bin").resolve(exeName("javac"));
        if (!Files.exists(javaExe)) {
            throw new IllegalStateException(sourceName + " (" + home + ") is missing " + javaExe);
        }
        if (!Files.exists(javacExe)) {
            throw new IllegalStateException(sourceName + " (" + home + ") is missing " + javacExe + " (full JDK 17 required)");
        }
        // Fast path when JAVA_HOME equals the currently running JVM home
        String curHome = System.getProperty("java.home");
        if (curHome != null) {
            try {
                if (Files.isSameFile(home, Path.of(curHome))) {
                    if (Runtime.version().feature() != 17) {
                        throw new IllegalStateException(sourceName + " (" + home + ") is Java "
                                + Runtime.version().feature() + ", expected JDK 17 (D2).");
                    }
                    return;
                }
            } catch (IOException ignored) {
                // Fall through to process check
            }
        }
        try {
            ProcessBuilder pb = new ProcessBuilder(javaExe.toString(), "-version");
            pb.redirectErrorStream(true);
            Process proc = pb.start();
            String out = new String(proc.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            boolean ok = proc.waitFor(15, TimeUnit.SECONDS);
            if (!ok) {
                proc.destroyForcibly();
                throw new IllegalStateException("Timed out checking java -version at " + javaExe);
            }
            String firstLine = out.isBlank() ? "<empty>" : out.strip().split("\\R", 2)[0];
            if (!VERSION_17_PATTERN.matcher(out).find()) {
                throw new IllegalStateException(sourceName + " (" + home + ") is not JDK 17 (got: " + firstLine + ")");
            }
        } catch (IOException | InterruptedException e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            throw new IllegalStateException("Failed to verify JDK 17 at " + home + ": " + e.getMessage(), e);
        }
    }

    public Path repoRoot() {
        return repoRoot;
    }

    public Path cacheDir() {
        return cacheDir;
    }

    public Path forgeServerDir() {
        return forgeServerDir;
    }

    public Path java17Home() {
        return java17Home;
    }

    public Path java17Exe() {
        return java17Home.resolve("bin").resolve(exeName("java"));
    }

    public Path javac17Exe() {
        return java17Home.resolve("bin").resolve(exeName("javac"));
    }

    public Path forgeServerJar() {
        return forgeServerDir.resolve("libraries/net/minecraftforge/forge/" + FORGE_FULL
                + "/forge-" + FORGE_FULL + "-server.jar");
    }

    public Path forgeUniversalJar() {
        return forgeServerDir.resolve("libraries/net/minecraftforge/forge/" + FORGE_FULL
                + "/forge-" + FORGE_FULL + "-universal.jar");
    }

    public Path vanillaSrgServerJar() {
        return forgeServerDir.resolve("libraries/net/minecraft/server/" + MC_VERSION + "-" + MCP_VERSION
                + "/server-" + MC_VERSION + "-" + MCP_VERSION + "-srg.jar");
    }

    public Path userdevJar() {
        return downloadsDir.resolve("forge-" + FORGE_FULL + "-userdev.jar");
    }

    public Path testModJar() {
        return repoRoot.resolve("testmods/build/libs/rotcennoc-testmod-0.1.0.jar");
    }

    public Path harnessModJar() {
        return repoRoot.resolve("verifier/harness/build/libs/rotcennoc-verifier-harness-0.1.0.jar");
    }

    public Path agentJar() {
        return repoRoot.resolve("verifier/build/libs/artynis-rotcennoc-verifier-agent.jar");
    }

    public Path bootJar() {
        return repoRoot.resolve("verifier/build/libs/artynis-rotcennoc-verifier-boot.jar");
    }

    private static Path gradleUserHome() {
        String gradleHome = System.getenv("GRADLE_USER_HOME");
        if (gradleHome != null && !gradleHome.isBlank()) {
            return Path.of(gradleHome.trim()).toAbsolutePath().normalize();
        }
        return Path.of(System.getProperty("user.home"), ".gradle").toAbsolutePath().normalize();
    }

    public Path patchedSourcesJar() {
        Path p = gradleUserHome().resolve(
                "caches/minecraftforge/forgegradle/mavenizer/caches/forge/net/minecraftforge/forge/"
                        + FORGE_FULL + "/patched.jar");
        if (!Files.exists(p)) {
            throw new IllegalStateException("ForgeGradle patched.jar not found at " + p + " (build testmods first)");
        }
        return p;
    }

    public Path forgeApiSourcesJar() {
        Path p = gradleUserHome().resolve(
                "caches/minecraftforge/forgegradle/mavenizer/caches/maven/forge/net/minecraftforge/forge/"
                        + FORGE_FULL + "/forge-" + FORGE_FULL + "-sources.jar");
        if (!Files.exists(p)) {
            throw new IllegalStateException("Forge API sources jar not found at " + p + " (build testmods first)");
        }
        return p;
    }

    public void ensureForgeServerInstalled() throws IOException, InterruptedException {
        Files.createDirectories(downloadsDir);
        Path installer = downloadsDir.resolve("forge-" + FORGE_FULL + "-installer.jar");
        if (!Files.exists(forgeServerJar())) {
            downloadIfMissing(FORGE_MAVEN + "forge-" + FORGE_FULL + "-installer.jar", installer);
            Files.createDirectories(forgeServerDir);
            System.out.println("[Setup] Installing Forge " + FORGE_FULL + " server into " + forgeServerDir);
            ProcessBuilder pb = new ProcessBuilder(
                    java17Exe().toString(), "-jar", installer.toString(),
                    "--installServer", forgeServerDir.toString());
            pb.directory(downloadsDir.toFile());
            pb.redirectErrorStream(true);
            Path logFile = downloadsDir.resolve("forge-install-console.log");
            pb.redirectOutput(logFile.toFile());
            Process proc = pb.start();
            int rc = proc.waitFor();
            if (rc != 0 || !Files.exists(forgeServerJar())) {
                throw new IllegalStateException("Forge installer failed (exit " + rc + "), see " + logFile);
            }
        }
        downloadIfMissing(FORGE_MAVEN + "forge-" + FORGE_FULL + "-userdev.jar", userdevJar());
    }

    public void ensureModsBuilt() throws IOException, InterruptedException {
        Path gradlew = repoRoot.resolve("testmods").resolve(isWindows() ? "gradlew.bat" : "gradlew");
        if (!Files.exists(gradlew)) {
            throw new IllegalStateException("Missing testmods Gradle wrapper at " + gradlew);
        }
        List<String> wrapperCmd;
        if (isWindows()) {
            wrapperCmd = List.of(gradlew.toString());
        } else {
            if (!Files.isExecutable(gradlew)) {
                gradlew.toFile().setExecutable(true, false);
            }
            wrapperCmd = Files.isExecutable(gradlew)
                    ? List.of(gradlew.toString())
                    : List.of("sh", gradlew.toString());
        }

        if (!Files.exists(testModJar()) || isDirNewerThan(repoRoot.resolve("testmods/src"), testModJar())) {
            List<String> cmd = new java.util.ArrayList<>(wrapperCmd);
            cmd.addAll(List.of("--no-daemon", "build"));
            runGradle(repoRoot.resolve("testmods"), cmd);
        }
        Path verifierJar = repoRoot.resolve("verifier/build/libs/artynis-rotcennoc-verifier-0.1.0.jar");
        boolean harnessStale = !Files.exists(harnessModJar())
                || isDirNewerThan(repoRoot.resolve("verifier/harness/src"), harnessModJar())
                || (Files.exists(verifierJar)
                && Files.getLastModifiedTime(verifierJar).compareTo(Files.getLastModifiedTime(harnessModJar())) > 0);
        if (harnessStale) {
            if (!Files.exists(verifierJar)) {
                throw new IllegalStateException("Missing verifier jar at " + verifierJar + "; run :verifier:jar first");
            }
            List<String> cmd = new java.util.ArrayList<>(wrapperCmd);
            cmd.addAll(List.of("-p", repoRoot.resolve("verifier/harness").toString(), "--no-daemon", "build"));
            runGradle(repoRoot.resolve("verifier/harness"), cmd);
        }
    }

    private static boolean isDirNewerThan(Path dir, Path targetFile) throws IOException {
        if (!Files.exists(dir) || !Files.exists(targetFile)) {
            return true;
        }
        var targetTime = Files.getLastModifiedTime(targetFile);
        try (var stream = Files.walk(dir)) {
            return stream.filter(Files::isRegularFile).anyMatch(p -> {
                try {
                    return Files.getLastModifiedTime(p).compareTo(targetTime) > 0;
                } catch (IOException e) {
                    return true;
                }
            });
        }
    }

    private void runGradle(Path workDir, List<String> cmd) throws IOException, InterruptedException {
        System.out.println("[Setup] Running " + String.join(" ", cmd));
        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.directory(workDir.toFile());
        pb.environment().put("JAVA_HOME", java17Home.toString());
        pb.environment().put("JAVA_TOOL_OPTIONS", "-Dfile.encoding=UTF-8");
        pb.inheritIO();
        int rc = pb.start().waitFor();
        if (rc != 0) {
            throw new IllegalStateException("Gradle build failed in " + workDir + " with exit code " + rc);
        }
    }

    private static void downloadIfMissing(String url, Path target) throws IOException, InterruptedException {
        if (Files.exists(target) && Files.size(target) > 1024) {
            return;
        }
        Files.createDirectories(target.getParent());
        System.out.println("[Setup] Downloading " + url + " -> " + target);
        HttpClient client = HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.NORMAL)
                .connectTimeout(Duration.ofSeconds(30))
                .build();
        HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofMinutes(3))
                .GET()
                .build();
        HttpResponse<InputStream> resp = client.send(req, HttpResponse.BodyHandlers.ofInputStream());
        if (resp.statusCode() != 200) {
            throw new IOException("HTTP " + resp.statusCode() + " downloading " + url);
        }
        Path tmp = target.resolveSibling(target.getFileName() + ".part");
        try (InputStream in = resp.body()) {
            Files.copy(in, tmp, StandardCopyOption.REPLACE_EXISTING);
        }
        Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
    }
}
