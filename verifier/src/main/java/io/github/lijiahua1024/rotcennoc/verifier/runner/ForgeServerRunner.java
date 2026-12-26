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
 * with optional mutated Forge server/universal jar overrides, collecting traces and timings.
 */
public final class ForgeServerRunner {
    private static final String SAVE_RELOAD_SCENARIO = "s09_block_entity_save_reload";
    private final ForgeEnvSetup env;

    public ForgeServerRunner(ForgeEnvSetup env) {
        this.env = env;
    }

    public record RunResult(
            int boot1Exit,
            int boot2Exit,
            long boot1WallMs,
            long boot2WallMs,
            Map<String, Double> scenarioMs,
            Path traceDir,
            Path boot1Log,
            Path boot2Log
    ) {
    }

    public RunResult run(Path workDir, Path traceDir, long seed, String side,
                         List<String> scenarios, Path mutatedServerJar, Path mutatedUniversalJar)
            throws IOException, InterruptedException {
        deleteTree(workDir);
        deleteTree(traceDir);
        Files.createDirectories(workDir);
        Files.createDirectories(traceDir);

        prepareRunDir(workDir, seed, mutatedServerJar, mutatedUniversalJar);

        String csv = String.join(",", scenarios);
        Path boot1Log = workDir.resolve("boot1.log");
        long t0 = System.nanoTime();
        int exit1 = launchForge(workDir, traceDir, seed, side, "main", csv, boot1Log);
        long boot1Ms = (System.nanoTime() - t0) / 1_000_000L;

        Map<String, Double> timings = new LinkedHashMap<>();
        mergeTimings(traceDir.resolve("timings-main.json"), timings);

        int exit2 = 0;
        long boot2Ms = 0L;
        Path boot2Log = workDir.resolve("boot2.log");
        boolean needsReload = scenarios.contains(SAVE_RELOAD_SCENARIO)
                && !Files.exists(traceDir.resolve(SAVE_RELOAD_SCENARIO + ".jsonl"))
                && Files.exists(traceDir.resolve(SAVE_RELOAD_SCENARIO + ".phase1.stage"));
        if (exit1 == 0 && needsReload) {
            long t1 = System.nanoTime();
            exit2 = launchForge(workDir, traceDir, seed, side, "reload", SAVE_RELOAD_SCENARIO, boot2Log);
            boot2Ms = (System.nanoTime() - t1) / 1_000_000L;
            mergeTimings(traceDir.resolve("timings-reload.json"), timings);
        }

        // Remove timing sidecars from traceDir if kept separately? Keep timings*.json outside .jsonl;
        // CompareMain only lists *.jsonl files, so timings-*.json do not interfere.
        return new RunResult(exit1, exit2, boot1Ms, boot2Ms, timings, traceDir, boot1Log, boot2Log);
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
            createJunction(dstLibs, srcLibs);
        } else {
            createOverlayLibraries(srcLibs, dstLibs, mutatedServerJar, mutatedUniversalJar);
        }
    }

    private void createOverlayLibraries(Path srcLibs, Path dstLibs, Path mutatedServerJar, Path mutatedUniversalJar)
            throws IOException, InterruptedException {
        Files.createDirectories(dstLibs);
        // Level 1: libraries/* except net
        junctionSiblingsExcept(srcLibs, dstLibs, "net");
        // Level 2: libraries/net/* except minecraftforge
        Path srcNet = srcLibs.resolve("net");
        Path dstNet = dstLibs.resolve("net");
        Files.createDirectories(dstNet);
        junctionSiblingsExcept(srcNet, dstNet, "minecraftforge");
        // Level 3: libraries/net/minecraftforge/* except forge
        Path srcMf = srcNet.resolve("minecraftforge");
        Path dstMf = dstNet.resolve("minecraftforge");
        Files.createDirectories(dstMf);
        junctionSiblingsExcept(srcMf, dstMf, "forge");
        // Level 4: libraries/net/minecraftforge/forge/1.20.1-47.4.32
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

    private static void junctionSiblingsExcept(Path srcDir, Path dstDir, String excludeName)
            throws IOException, InterruptedException {
        try (Stream<Path> children = Files.list(srcDir)) {
            for (Path child : children.toList()) {
                String name = child.getFileName().toString();
                if (name.equals(excludeName)) {
                    continue;
                }
                if (Files.isDirectory(child)) {
                    createJunction(dstDir.resolve(name), child);
                } else {
                    Files.copy(child, dstDir.resolve(name), StandardCopyOption.REPLACE_EXISTING);
                }
            }
        }
    }

    private static void createJunction(Path link, Path target) throws IOException, InterruptedException {
        ProcessBuilder pb = new ProcessBuilder("cmd", "/c", "mklink", "/J", link.toString(), target.toString());
        pb.redirectErrorStream(true);
        Process p = pb.start();
        String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        int rc = p.waitFor();
        if (rc != 0) {
            throw new IOException("mklink /J failed (" + rc + "): " + out);
        }
    }

    private int launchForge(Path workDir, Path traceDir, long seed, String side,
                            String phase, String scenariosCsv, Path logFile) throws IOException, InterruptedException {
        List<String> cmd = new ArrayList<>();
        cmd.add(env.java17Exe().toString());
        cmd.add("-Xmx1536M");
        cmd.add("-Dfile.encoding=UTF-8");
        cmd.add("-Drotcennoc.verifier.out=" + traceDir.toAbsolutePath());
        cmd.add("-Drotcennoc.verifier.side=" + side);
        cmd.add("-Drotcennoc.verifier.seed=" + seed);
        cmd.add("-Drotcennoc.verifier.phase=" + phase);
        cmd.add("-Drotcennoc.verifier.scenarios=" + scenariosCsv);
        cmd.add("@libraries/net/minecraftforge/forge/" + ForgeEnvSetup.FORGE_FULL + "/win_args.txt");
        cmd.add("--nogui");

        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.directory(workDir.toFile());
        pb.redirectErrorStream(true);
        pb.redirectOutput(logFile.toFile());
        Process proc = pb.start();
        boolean finished = proc.waitFor(120, TimeUnit.SECONDS);
        if (!finished) {
            proc.destroyForcibly();
            proc.waitFor(10, TimeUnit.SECONDS);
            return -1;
        }
        return proc.exitValue();
    }

    private static void mergeTimings(Path timingFile, Map<String, Double> out) throws IOException {
        if (!Files.exists(timingFile)) {
            return;
        }
        JsonObject root = JsonParser.parseString(Files.readString(timingFile, StandardCharsets.UTF_8)).getAsJsonObject();
        if (root.has("scenariosMs") && root.get("scenariosMs").isJsonObject()) {
            for (Map.Entry<String, JsonElement> e : root.getAsJsonObject("scenariosMs").entrySet()) {
                out.merge(e.getKey(), e.getValue().getAsDouble(), Double::sum);
            }
        }
    }

    /** Safely deletes a directory tree without following Windows NTFS directory junctions. */
    public static void deleteTree(Path root) throws IOException {
        if (!Files.exists(root) && !Files.isSymbolicLink(root)) {
            return;
        }
        deleteTreeRecursive(root);
    }

    private static void deleteTreeRecursive(Path path) throws IOException {
        // On Windows, NTFS directory junctions report isDirectory=true and isSymbolicLink=true (or reparse point).
        // Calling Files.delete(junction) removes only the junction itself, never the target!
        if (Files.isSymbolicLink(path) || isWindowsJunction(path)) {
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
            Object reparse = Files.getAttribute(path, "dos:attributes");
            // Symbolic link check already handles standard symlinks; for NTFS junctions,
            // toRealPath() differs from toAbsolutePath().normalize() when parent is normalized.
            if (Files.isDirectory(path)) {
                Path abs = path.toAbsolutePath().normalize();
                Path real = path.toRealPath();
                return !abs.equals(real);
            }
            return reparse == null;
        } catch (IOException e) {
            return false;
        }
    }
}
