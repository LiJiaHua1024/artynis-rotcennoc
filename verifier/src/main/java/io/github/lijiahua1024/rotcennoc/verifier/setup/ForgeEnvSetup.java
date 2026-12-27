package io.github.lijiahua1024.rotcennoc.verifier.setup;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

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
import java.security.MessageDigest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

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
    private static final String MOJANG_MANIFEST_URL = "https://piston-meta.mojang.com/mc/game/version_manifest_v2.json";
    private static final String MOJANG_RESOURCES_URL = "https://resources.download.minecraft.net/";
    private static final Gson PRETTY_GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
    private static final Pattern VERSION_17_PATTERN = Pattern.compile(
            "(?:version\\s+\"17(?:[.\\-+_\"]|$)|openjdk\\s+17(?:[.\\-+_\\s]|$))", Pattern.CASE_INSENSITIVE);

    private final Path repoRoot;
    private final Path cacheDir;
    private final Path downloadsDir;
    private final Path forgeServerDir;
    private final Path forgeClientDir;
    private final Path mcClientLibsDir;
    private final Path mcNativesDir;
    private final Path mcAssetsDir;
    private final Path java17Home;

    public record ClientLaunchMeta(
            String os,
            String mainClass,
            String nativesDir,
            String assetsDir,
            String assetIndex,
            String forgeLibrariesDir,
            List<String> mcLibs,
            List<String> forgeLibs,
            List<String> jvmArgs,
            List<String> gameArgs
    ) {
    }

    public ForgeEnvSetup(Path repoRoot) {
        this.repoRoot = repoRoot.toAbsolutePath().normalize();
        this.cacheDir = this.repoRoot.resolve("verifier").resolve(".cache");
        this.downloadsDir = this.cacheDir.resolve("downloads");
        this.forgeServerDir = this.cacheDir.resolve("forge-server");
        this.forgeClientDir = this.cacheDir.resolve("forge-client");
        this.mcClientLibsDir = this.cacheDir.resolve("mc-client-libs");
        this.mcNativesDir = this.cacheDir.resolve("mc-natives-" + (isWindows() ? "win" : mojangOsName()));
        this.mcAssetsDir = this.cacheDir.resolve("mc-assets");
        this.java17Home = resolveJava17Home();
    }

    public static String mojangOsName() {
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        if (os.contains("win")) return "windows";
        if (os.contains("mac") || os.contains("darwin")) return "osx";
        return "linux";
    }

    public static String hostArchKind() {
        String arch = System.getProperty("os.arch", "").toLowerCase(Locale.ROOT);
        if (arch.contains("aarch64") || arch.contains("arm64")) return "arm64";
        if (arch.contains("64")) return "x64";
        return "x86";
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

    public Path forgeClientDir() {
        return forgeClientDir;
    }

    public Path mcClientLibsDir() {
        return mcClientLibsDir;
    }

    public Path mcNativesDir() {
        return mcNativesDir;
    }

    public Path mcAssetsDir() {
        return mcAssetsDir;
    }

    public Path clientLaunchMetaFile() {
        return cacheDir.resolve("client-launch-meta.json");
    }

    public Path forgeClientJar() {
        return forgeClientDir.resolve("libraries/net/minecraftforge/forge/" + FORGE_FULL
                + "/forge-" + FORGE_FULL + "-client.jar");
    }

    public Path forgeClientUniversalJar() {
        return forgeClientDir.resolve("libraries/net/minecraftforge/forge/" + FORGE_FULL
                + "/forge-" + FORGE_FULL + "-universal.jar");
    }

    public Path vanillaSrgClientJar() {
        return forgeClientDir.resolve("libraries/net/minecraft/client/" + MC_VERSION + "-" + MCP_VERSION
                + "/client-" + MC_VERSION + "-" + MCP_VERSION + "-srg.jar");
    }

    public Path forgeClientVersionJson() {
        String verId = MC_VERSION + "-forge-" + FORGE_VERSION;
        return forgeClientDir.resolve("versions").resolve(verId).resolve(verId + ".json");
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

    /**
     * Installs real Forge 1.20.1-47.4.32 client into {@code verifier/.cache/forge-client},
     * downloads vanilla MC 1.20.1 client libraries, extracts OS natives, fetches sounds.json /
     * core sound effects / icons, and writes {@code verifier/.cache/client-launch-meta.json}.
     */
    public ClientLaunchMeta ensureForgeClientInstalled() throws IOException, InterruptedException {
        Files.createDirectories(downloadsDir);
        Path installer = downloadsDir.resolve("forge-" + FORGE_FULL + "-installer.jar");
        if (!Files.exists(forgeClientJar()) || !Files.exists(forgeClientVersionJson())) {
            downloadIfMissing(FORGE_MAVEN + "forge-" + FORGE_FULL + "-installer.jar", installer);
            Files.createDirectories(forgeClientDir);
            Path profiles = forgeClientDir.resolve("launcher_profiles.json");
            if (!Files.exists(profiles)) {
                Files.writeString(profiles, "{\"profiles\":{}}\n", StandardCharsets.UTF_8);
            }
            System.out.println("[Setup] Installing Forge " + FORGE_FULL + " client into " + forgeClientDir);
            ProcessBuilder pb = new ProcessBuilder(
                    java17Exe().toString(), "-jar", installer.toString(),
                    "--installClient", forgeClientDir.toString());
            pb.directory(downloadsDir.toFile());
            pb.redirectErrorStream(true);
            Path logFile = downloadsDir.resolve("forge-install-client-console.log");
            pb.redirectOutput(logFile.toFile());
            Process proc = pb.start();
            int rc = proc.waitFor();
            if (rc != 0 || !Files.exists(forgeClientJar()) || !Files.exists(forgeClientVersionJson())) {
                throw new IllegalStateException("Forge client installer failed (exit " + rc + "), see " + logFile);
            }
        }
        downloadIfMissing(FORGE_MAVEN + "forge-" + FORGE_FULL + "-userdev.jar", userdevJar());
        return ensureClientLibsAndAssets();
    }

    public ClientLaunchMeta loadClientLaunchMeta() throws IOException {
        Path f = clientLaunchMetaFile();
        if (!Files.exists(f)) {
            throw new IllegalStateException("Missing client launch metadata at " + f + "; run client-setup first");
        }
        return PRETTY_GSON.fromJson(Files.readString(f, StandardCharsets.UTF_8), ClientLaunchMeta.class);
    }

    private ClientLaunchMeta ensureClientLibsAndAssets() throws IOException, InterruptedException {
        Files.createDirectories(mcClientLibsDir);
        Files.createDirectories(mcNativesDir);
        Files.createDirectories(mcAssetsDir.resolve("indexes"));
        Files.createDirectories(mcAssetsDir.resolve("objects"));

        Path versionJson = downloadsDir.resolve("mc-" + MC_VERSION + ".json");
        if (!Files.exists(versionJson) || Files.size(versionJson) < 1024) {
            byte[] manifestBytes = fetchBytes(MOJANG_MANIFEST_URL);
            JsonObject manifest = JsonParser.parseString(new String(manifestBytes, StandardCharsets.UTF_8)).getAsJsonObject();
            String verUrl = null;
            for (JsonElement el : manifest.getAsJsonArray("versions")) {
                JsonObject v = el.getAsJsonObject();
                if (MC_VERSION.equals(v.get("id").getAsString())) {
                    verUrl = v.get("url").getAsString();
                    break;
                }
            }
            if (verUrl == null) {
                throw new IllegalStateException("MC " + MC_VERSION + " not found in Mojang version manifest");
            }
            downloadIfMissing(verUrl, versionJson);
        }

        JsonObject mcMeta = JsonParser.parseString(Files.readString(versionJson, StandardCharsets.UTF_8)).getAsJsonObject();
        JsonObject assetIndexObj = mcMeta.getAsJsonObject("assetIndex");
        String assetIndexId = assetIndexObj.get("id").getAsString();
        Path assetIndexFile = mcAssetsDir.resolve("indexes").resolve(assetIndexId + ".json");
        downloadIfMissing(assetIndexObj.get("url").getAsString(), assetIndexFile);
        ensureEssentialAssets(assetIndexFile);

        String curOs = mojangOsName();
        record DownloadItem(String url, Path dest, boolean isNative) {
        }
        List<DownloadItem> items = new ArrayList<>();
        List<String> mcLibPaths = new ArrayList<>();

        for (JsonElement libEl : mcMeta.getAsJsonArray("libraries")) {
            JsonObject lib = libEl.getAsJsonObject();
            if (!ruleAllowsCurrentOs(lib.has("rules") ? lib.getAsJsonArray("rules") : null)) {
                continue;
            }
            if (!lib.has("downloads")) {
                continue;
            }
            JsonObject dls = lib.getAsJsonObject("downloads");
            if (dls.has("artifact") && dls.get("artifact").isJsonObject()) {
                JsonObject art = dls.getAsJsonObject("artifact");
                String relPath = art.get("path").getAsString();
                if (!isWrongArchNative(relPath)) {
                    Path dest = mcClientLibsDir.resolve(relPath);
                    boolean isNat = isNativeForCurrentOs(relPath);
                    items.add(new DownloadItem(art.get("url").getAsString(), dest, isNat));
                    mcLibPaths.add(dest.toAbsolutePath().normalize().toString());
                }
            }
            if (dls.has("classifiers") && lib.has("natives")) {
                JsonObject natives = lib.getAsJsonObject("natives");
                if (natives.has(curOs)) {
                    String natKey = natives.get(curOs).getAsString();
                    JsonObject classifiers = dls.getAsJsonObject("classifiers");
                    if (classifiers.has(natKey)) {
                        JsonObject natArt = classifiers.getAsJsonObject(natKey);
                        Path dest = mcClientLibsDir.resolve(natArt.get("path").getAsString());
                        items.add(new DownloadItem(natArt.get("url").getAsString(), dest, true));
                    }
                }
            }
        }

        // Download MC client libraries concurrently (reusing forge-client / forge-server libraries where present)
        List<Path> nativeJars = new ArrayList<>();
        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            List<Future<DownloadItem>> futures = new ArrayList<>(items.size());
            for (DownloadItem it : items) {
                futures.add(pool.submit(() -> {
                    if (!Files.exists(it.dest) || Files.size(it.dest) == 0) {
                        Path rel = mcClientLibsDir.relativize(it.dest);
                        boolean reused = false;
                        for (Path base : List.of(forgeClientDir.resolve("libraries"), forgeServerDir.resolve("libraries"))) {
                            Path cand = base.resolve(rel);
                            if (Files.exists(cand) && Files.size(cand) > 0) {
                                Files.createDirectories(it.dest.getParent());
                                Files.copy(cand, it.dest, StandardCopyOption.REPLACE_EXISTING);
                                reused = true;
                                break;
                            }
                        }
                        if (!reused && it.url != null && !it.url.isBlank()) {
                            downloadIfMissing(it.url, it.dest);
                        }
                    }
                    return it;
                }));
            }
            for (Future<DownloadItem> f : futures) {
                try {
                    DownloadItem done = f.get();
                    if (done.isNative && Files.exists(done.dest)) {
                        nativeJars.add(done.dest);
                    }
                } catch (java.util.concurrent.ExecutionException ee) {
                    Throwable cause = ee.getCause();
                    if (cause instanceof IOException ioe) throw ioe;
                    if (cause instanceof InterruptedException ie) throw ie;
                    throw new IOException("Client library download failed: " + cause, cause);
                }
            }
        } finally {
            pool.shutdownNow();
        }

        for (Path nj : nativeJars) {
            extractNativeBinaries(nj, mcNativesDir);
        }

        // Parse Forge client version JSON
        JsonObject forgeMeta = JsonParser.parseString(
                Files.readString(forgeClientVersionJson(), StandardCharsets.UTF_8)).getAsJsonObject();
        Path forgeLibsDir = forgeClientDir.resolve("libraries");
        List<String> forgeLibPaths = new ArrayList<>();
        Set<String> seenForgeLibs = new LinkedHashSet<>();
        for (JsonElement libEl : forgeMeta.getAsJsonArray("libraries")) {
            JsonObject lib = libEl.getAsJsonObject();
            if (!lib.has("downloads")) continue;
            JsonObject dls = lib.getAsJsonObject("downloads");
            if (!dls.has("artifact") || !dls.get("artifact").isJsonObject()) continue;
            JsonObject art = dls.getAsJsonObject("artifact");
            String relPath = art.has("path") ? art.get("path").getAsString() : "";
            if (relPath.isBlank()) continue;
            Path p = forgeLibsDir.resolve(relPath).toAbsolutePath().normalize();
            String url = art.has("url") ? art.get("url").getAsString() : "";
            if (!Files.exists(p) && !url.isBlank()) {
                downloadIfMissing(url, p);
            }
            if (Files.exists(p) && seenForgeLibs.add(p.toString())) {
                forgeLibPaths.add(p.toString());
            }
        }

        List<String> jvmArgs = new ArrayList<>();
        List<String> gameArgs = new ArrayList<>();
        if (forgeMeta.has("arguments") && forgeMeta.get("arguments").isJsonObject()) {
            JsonObject argsObj = forgeMeta.getAsJsonObject("arguments");
            if (argsObj.has("jvm") && argsObj.get("jvm").isJsonArray()) {
                for (JsonElement e : argsObj.getAsJsonArray("jvm")) {
                    if (e.isJsonPrimitive() && e.getAsJsonPrimitive().isString()) {
                        jvmArgs.add(e.getAsString());
                    }
                }
            }
            if (argsObj.has("game") && argsObj.get("game").isJsonArray()) {
                for (JsonElement e : argsObj.getAsJsonArray("game")) {
                    if (e.isJsonPrimitive() && e.getAsJsonPrimitive().isString()) {
                        gameArgs.add(e.getAsString());
                    }
                }
            }
        }
        String mainClass = forgeMeta.get("mainClass").getAsString();

        ClientLaunchMeta out = new ClientLaunchMeta(
                curOs,
                mainClass,
                mcNativesDir.toAbsolutePath().normalize().toString(),
                mcAssetsDir.toAbsolutePath().normalize().toString(),
                assetIndexId,
                forgeLibsDir.toAbsolutePath().normalize().toString(),
                mcLibPaths,
                forgeLibPaths,
                jvmArgs,
                gameArgs
        );
        Files.writeString(clientLaunchMetaFile(), PRETTY_GSON.toJson(out), StandardCharsets.UTF_8);
        return out;
    }

    /**
     * Fetches essential lightweight MC assets needed for clean client startup and SoundEngine tests
     * (sounds.json, icons, and core short UI/block/entity sound effects; skips large music tracks).
     */
    private void ensureEssentialAssets(Path assetIndexFile) throws IOException, InterruptedException {
        JsonObject idx = JsonParser.parseString(Files.readString(assetIndexFile, StandardCharsets.UTF_8)).getAsJsonObject();
        JsonObject objects = idx.getAsJsonObject("objects");
        if (objects == null) {
            return;
        }
        record AssetTask(String hash, Path dest) {
        }
        List<AssetTask> tasks = new ArrayList<>();
        for (Map.Entry<String, JsonElement> e : objects.entrySet()) {
            String key = e.getKey();
            if (!isEssentialAssetKey(key)) {
                continue;
            }
            JsonObject obj = e.getValue().getAsJsonObject();
            String hash = obj.get("hash").getAsString();
            String prefix = hash.substring(0, 2);
            Path dest = mcAssetsDir.resolve("objects").resolve(prefix).resolve(hash);
            if (!Files.exists(dest) || Files.size(dest) == 0) {
                tasks.add(new AssetTask(hash, dest));
            }
        }
        if (tasks.isEmpty()) {
            return;
        }
        System.out.println("[Setup] Downloading " + tasks.size() + " essential MC assets (sounds.json, core SFX, icons)...");
        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            List<Future<Void>> futures = new ArrayList<>(tasks.size());
            for (AssetTask t : tasks) {
                futures.add(pool.submit(() -> {
                    String url = MOJANG_RESOURCES_URL + t.hash.substring(0, 2) + "/" + t.hash;
                    downloadWithExpectedSha1(url, t.dest, t.hash);
                    return null;
                }));
            }
            for (Future<Void> f : futures) {
                try {
                    f.get();
                } catch (java.util.concurrent.ExecutionException ee) {
                    Throwable cause = ee.getCause();
                    if (cause instanceof IOException ioe) throw ioe;
                    if (cause instanceof InterruptedException ie) throw ie;
                    throw new IOException("Asset download failed: " + cause, cause);
                }
            }
        } finally {
            pool.shutdownNow();
        }
    }

    private static boolean isEssentialAssetKey(String key) {
        if (key.startsWith("minecraft/sounds/")) {
            return key.startsWith("minecraft/sounds/random/click")
                    || key.startsWith("minecraft/sounds/random/pop")
                    || key.startsWith("minecraft/sounds/random/levelup")
                    || key.startsWith("minecraft/sounds/ui/button/")
                    || key.startsWith("minecraft/sounds/dig/stone")
                    || key.startsWith("minecraft/sounds/step/stone")
                    || key.startsWith("minecraft/sounds/mob/pig/say")
                    || key.startsWith("minecraft/sounds/note/harp");
        }
        if (key.startsWith("minecraft/lang/")) {
            return key.equals("minecraft/lang/en_us.json");
        }
        if (key.startsWith("realms/")) {
            return false;
        }
        // Keep all other lightweight vanilla assets (sounds.json, icons, fonts/unifont,
        // built-in resourcepacks high_contrast & programmer_art, textures/panorama, pack.mcmeta)
        // so resource pack reloads and TitleScreen transitions emit zero missing-asset errors.
        return true;
    }

    private static boolean ruleAllowsCurrentOs(JsonArray rules) {
        if (rules == null || rules.isEmpty()) {
            return true;
        }
        String curOs = mojangOsName();
        String curArch = hostArchKind();
        boolean allowed = false;
        for (JsonElement el : rules) {
            JsonObject r = el.getAsJsonObject();
            String action = r.has("action") ? r.get("action").getAsString() : "allow";
            boolean matched = true;
            if (r.has("os") && r.get("os").isJsonObject()) {
                JsonObject osRule = r.getAsJsonObject("os");
                if (osRule.has("name") && !curOs.equals(osRule.get("name").getAsString())) {
                    matched = false;
                }
                if (osRule.has("arch")) {
                    String arch = osRule.get("arch").getAsString().toLowerCase(Locale.ROOT);
                    if ("x64".equals(curArch) && !(arch.equals("x64") || arch.equals("x86_64") || arch.equals("amd64"))) {
                        matched = false;
                    } else if ("arm64".equals(curArch) && !(arch.equals("arm64") || arch.equals("aarch64"))) {
                        matched = false;
                    } else if ("x86".equals(curArch) && !(arch.equals("x86") || arch.equals("i386") || arch.equals("i686"))) {
                        matched = false;
                    }
                }
            }
            if (matched) {
                allowed = "allow".equals(action);
            }
        }
        return allowed;
    }

    private static boolean isWrongArchNative(String pathStr) {
        String curArch = hostArchKind();
        String low = pathStr.toLowerCase(Locale.ROOT);
        if ("x64".equals(curArch)) {
            return low.contains("-arm64") || low.contains("-aarch_64") || low.contains("-aarch64") || low.contains("-windows-x86.");
        }
        if ("arm64".equals(curArch)) {
            return low.contains("-x86_64") || low.contains("-windows-x86.") || low.contains("-natives-windows.") || low.contains("-natives-macos.");
        }
        return false;
    }

    private static boolean isNativeForCurrentOs(String pathStr) {
        String curOs = mojangOsName();
        if ("windows".equals(curOs)) return pathStr.contains("-natives-windows");
        if ("linux".equals(curOs)) return pathStr.contains("-natives-linux");
        return pathStr.contains("-natives-macos") || pathStr.contains("-natives-osx");
    }

    private static boolean isNativeBinary(String entryName) {
        String curOs = mojangOsName();
        String base = entryName.contains("/") ? entryName.substring(entryName.lastIndexOf('/') + 1) : entryName;
        if ("windows".equals(curOs)) return base.endsWith(".dll");
        if ("linux".equals(curOs)) return base.endsWith(".so") || base.contains(".so.");
        return base.endsWith(".dylib") || base.endsWith(".jnilib");
    }

    private static void extractNativeBinaries(Path nativeJar, Path outDir) throws IOException {
        try (ZipFile zf = new ZipFile(nativeJar.toFile())) {
            Enumeration<? extends ZipEntry> en = zf.entries();
            while (en.hasMoreElements()) {
                ZipEntry ze = en.nextElement();
                if (ze.isDirectory()) continue;
                String name = ze.getName();
                if (!isNativeBinary(name)) continue;
                String base = name.contains("/") ? name.substring(name.lastIndexOf('/') + 1) : name;
                Path out = outDir.resolve(base);
                if (!Files.exists(out)) {
                    try (InputStream is = zf.getInputStream(ze)) {
                        Files.copy(is, out, StandardCopyOption.REPLACE_EXISTING);
                    }
                }
            }
        }
    }

    private static byte[] fetchBytes(String url) throws IOException, InterruptedException {
        HttpClient client = HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.NORMAL)
                .connectTimeout(Duration.ofSeconds(30))
                .build();
        HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofMinutes(2))
                .GET()
                .build();
        HttpResponse<byte[]> resp = client.send(req, HttpResponse.BodyHandlers.ofByteArray());
        if (resp.statusCode() != 200) {
            throw new IOException("HTTP " + resp.statusCode() + " fetching " + url);
        }
        return resp.body();
    }

    private static void downloadWithExpectedSha1(String url, Path target, String expectedSha1)
            throws IOException, InterruptedException {
        if (Files.exists(target) && Files.size(target) > 0) {
            return;
        }
        Files.createDirectories(target.getParent());
        byte[] data = fetchBytes(url);
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-1");
            String actual = HexFormat.of().formatHex(md.digest(data));
            if (expectedSha1 != null && !expectedSha1.equalsIgnoreCase(actual)) {
                throw new IOException("SHA-1 mismatch for " + url + ": expected " + expectedSha1 + ", got " + actual);
            }
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IOException(e);
        }
        Path tmp = target.resolveSibling(target.getFileName() + ".part");
        Files.write(tmp, data);
        Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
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
