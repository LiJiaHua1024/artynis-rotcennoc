package io.github.lijiahua1024.rotcennoc.verifier.setup;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.List;

/**
 * Self-contained setup for the Forge 1.20.1-47.4.32 verifier environment.
 * Downloads Forge installer and userdev into verifier/.cache/ (never referencing pilot/),
 * installs the Forge server into verifier/.cache/forge-server/, and builds testmods + verifier/harness.
 */
public final class ForgeEnvSetup {
    public static final String MC_VERSION = "1.20.1";
    public static final String FORGE_VERSION = "47.4.32";
    public static final String MCP_VERSION = "20230612.114412";
    public static final String FORGE_FULL = MC_VERSION + "-" + FORGE_VERSION;
    public static final Path DEFAULT_JAVA17 = Path.of("C:\\Program Files\\Java\\jdk-17");

    private static final String FORGE_MAVEN = "https://maven.minecraftforge.net/net/minecraftforge/forge/" + FORGE_FULL + "/";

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

    public static Path resolveJava17Home() {
        String env = System.getenv("JAVA17_HOME");
        if (env != null && !env.isBlank() && Files.exists(Path.of(env, "bin", "java.exe"))) {
            return Path.of(env);
        }
        if (Files.exists(DEFAULT_JAVA17.resolve("bin\\java.exe"))) {
            return DEFAULT_JAVA17;
        }
        String javaHome = System.getProperty("java.home");
        if (javaHome != null && Runtime.version().feature() == 17) {
            return Path.of(javaHome);
        }
        throw new IllegalStateException("JDK 17 not found at " + DEFAULT_JAVA17 + " and JAVA17_HOME is unset");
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

    public Path java17Exe() {
        return java17Home.resolve("bin").resolve("java.exe");
    }

    public Path javac17Exe() {
        return java17Home.resolve("bin").resolve("javac.exe");
    }

    public Path forgeServerJar() {
        return forgeServerDir.resolve("libraries\\net\\minecraftforge\\forge\\" + FORGE_FULL
                + "\\forge-" + FORGE_FULL + "-server.jar");
    }

    public Path forgeUniversalJar() {
        return forgeServerDir.resolve("libraries\\net\\minecraftforge\\forge\\" + FORGE_FULL
                + "\\forge-" + FORGE_FULL + "-universal.jar");
    }

    public Path vanillaSrgServerJar() {
        return forgeServerDir.resolve("libraries\\net\\minecraft\\server\\" + MC_VERSION + "-" + MCP_VERSION
                + "\\server-" + MC_VERSION + "-" + MCP_VERSION + "-srg.jar");
    }

    public Path userdevJar() {
        return downloadsDir.resolve("forge-" + FORGE_FULL + "-userdev.jar");
    }

    public Path testModJar() {
        return repoRoot.resolve("testmods\\build\\libs\\rotcennoc-testmod-0.1.0.jar");
    }

    public Path harnessModJar() {
        return repoRoot.resolve("verifier\\harness\\build\\libs\\rotcennoc-verifier-harness-0.1.0.jar");
    }

    public Path patchedSourcesJar() {
        String gradleHome = System.getenv("GRADLE_USER_HOME");
        Path base = (gradleHome != null && !gradleHome.isBlank())
                ? Path.of(gradleHome)
                : Path.of(System.getProperty("user.home"), ".gradle");
        Path p = base.resolve("caches\\minecraftforge\\forgegradle\\mavenizer\\caches\\forge\\net\\minecraftforge\\forge\\"
                + FORGE_FULL + "\\patched.jar");
        if (!Files.exists(p)) {
            throw new IllegalStateException("ForgeGradle patched.jar not found at " + p + " (build testmods first)");
        }
        return p;
    }

    public Path forgeApiSourcesJar() {
        String gradleHome = System.getenv("GRADLE_USER_HOME");
        Path base = (gradleHome != null && !gradleHome.isBlank())
                ? Path.of(gradleHome)
                : Path.of(System.getProperty("user.home"), ".gradle");
        Path p = base.resolve("caches\\minecraftforge\\forgegradle\\mavenizer\\caches\\maven\\forge\\net\\minecraftforge\\forge\\"
                + FORGE_FULL + "\\forge-" + FORGE_FULL + "-sources.jar");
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
            // Run installer with cwd=downloadsDir so installer log stays in verifier/.cache/downloads/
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
        Path gradlew = repoRoot.resolve("testmods\\gradlew.bat");
        if (!Files.exists(gradlew)) {
            throw new IllegalStateException("Missing testmods Gradle wrapper at " + gradlew);
        }
        if (!Files.exists(testModJar())) {
            runGradle(repoRoot.resolve("testmods"), List.of(gradlew.toString(), "--no-daemon", "build"));
        }
        if (!Files.exists(harnessModJar())) {
            runGradle(repoRoot.resolve("verifier\\harness"),
                    List.of(gradlew.toString(), "-p", repoRoot.resolve("verifier\\harness").toString(), "--no-daemon", "build"));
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
