package io.github.lijiahua1024.rotcennoc.verifier;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import io.github.lijiahua1024.rotcennoc.verifier.mutator.AutoRevertGenerator;
import io.github.lijiahua1024.rotcennoc.verifier.mutator.ForgeMutator;
import io.github.lijiahua1024.rotcennoc.verifier.mutator.HunkAnalyzer;
import io.github.lijiahua1024.rotcennoc.verifier.runner.ForgeClientRunner;
import io.github.lijiahua1024.rotcennoc.verifier.runner.ForgeServerRunner;
import io.github.lijiahua1024.rotcennoc.verifier.setup.ForgeEnvSetup;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * Unified cross-platform CLI for the Artynis Rotcennoc verifier suite.
 *
 * Commands:
 *   setup
 *   baseline [--out <dir>]
 *   determinism [runs=20] [parallel=1] [--shard k/n] [--baseline-dir <dir>] [--out <json>] [--allow-local-full]
 *   patch-reverts [catalog=verifier/mutations.json] [parallel=1] [--shard k/n] [--baseline-dir <dir>] [--out <json>] [--limit N] [--allow-local-full]
 *   adversarial [catalog=verifier/adversarial-mutations.json] [parallel=1] [--shard k/n] [--baseline-dir <dir>] [--out <json>] [--limit N] [--allow-local-full]
 *   random-trace-check [count=100] [seed=20261226] [--baseline-dir <dir>] [--out <json>]
 *   verify-all [runs=20] [parallel=1] [--allow-local-full]
 *   merge-determinism --shards-dir <dir> --expected-shards <N> --expected-runs <R> [--out <json>]
 *   merge-mutations <label> --catalog <file> --shards-dir <dir> --expected-shards <N> [--out <json>]
 *
 * Resource limit options:
 *   --parallel <N>        (default: 1)
 *   --max-threads <N>     (local default: 2, CI default: 0 = uncapped)
 *   --low-priority / --no-low-priority (local default: true, CI default: false)
 *   --no-pin-affinity     (disable Windows CPU affinity pinning)
 *   --allow-local-full    (required to run full suites locally outside CI)
 */
public final class VerifierSuiteMain {
    private static final long DEFAULT_SEED = 20261226L;
    private static final String SAVE_RELOAD = "s09_block_entity_save_reload";
    private static final Gson PRETTY_GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
    private static final Set<Verdict.Cause> REAL_DIFF_CAUSES = EnumSet.of(
            Verdict.Cause.VALUE,
            Verdict.Cause.MISSING_ENTRY,
            Verdict.Cause.EXTRA_ENTRY,
            Verdict.Cause.SWAPPED,
            Verdict.Cause.CRASHED
    );

    private final Path repoRoot;
    private final Path verifierDir;
    private Path scenariosFile;
    private final Path rulesFile;
    private final Path clientScenariosFile;
    private final Path clientRulesFile;
    private ForgeEnvSetup env;
    private ForgeServerRunner runner;
    private ForgeClientRunner clientRunner;
    private final ForgeServerRunner.RunOptions runOptions;
    private Path baselineDirOverride;
    private boolean skipModBuild;

    public VerifierSuiteMain(Path repoRoot) {
        this(repoRoot, ForgeServerRunner.RunOptions.defaults());
    }

    public VerifierSuiteMain(Path repoRoot, ForgeServerRunner.RunOptions runOptions) {
        this.repoRoot = repoRoot.toAbsolutePath().normalize();
        this.verifierDir = this.repoRoot.resolve("verifier");
        this.scenariosFile = this.verifierDir.resolve("scenarios.txt");
        this.rulesFile = this.verifierDir.resolve("rules.json");
        this.clientScenariosFile = this.verifierDir.resolve("client-scenarios.txt");
        this.clientRulesFile = this.verifierDir.resolve("client-rules.json");
        this.runOptions = runOptions != null ? runOptions : ForgeServerRunner.RunOptions.defaults();
    }

    private ForgeEnvSetup env() {
        if (this.env == null) {
            this.env = new ForgeEnvSetup(this.repoRoot);
        }
        return this.env;
    }

    private ForgeServerRunner runner() {
        if (this.runner == null) {
            this.runner = new ForgeServerRunner(env(), runOptions);
        }
        return this.runner;
    }

    private ForgeClientRunner clientRunner() {
        if (this.clientRunner == null) {
            this.clientRunner = new ForgeClientRunner(env(), runOptions);
        }
        return this.clientRunner;
    }

    public void setSkipModBuild(boolean skipModBuild) {
        this.skipModBuild = skipModBuild;
    }

    public void setBaselineDirOverride(Path baselineDirOverride) {
        this.baselineDirOverride = baselineDirOverride != null ? baselineDirOverride.toAbsolutePath().normalize() : null;
    }

    public void setScenariosFileOverride(Path scenariosFileOverride) {
        if (scenariosFileOverride != null) {
            this.scenariosFile = scenariosFileOverride.toAbsolutePath().normalize();
        }
    }

    private static final class CliArgs {
        final String command;
        final List<String> positional = new ArrayList<>();
        final Map<String, String> options = new LinkedHashMap<>();
        final Set<String> flags = new java.util.HashSet<>();

        CliArgs(String[] rawArgs) {
            String cmd = null;
            for (int i = 0; i < rawArgs.length; i++) {
                String a = rawArgs[i];
                if (a.startsWith("--")) {
                    int eq = a.indexOf('=');
                    if (eq > 0) {
                        options.put(a.substring(2, eq), a.substring(eq + 1));
                    } else {
                        String key = a.substring(2);
                        if (isValueOption(key) && i + 1 < rawArgs.length) {
                            options.put(key, rawArgs[++i]);
                        } else {
                            flags.add(key);
                        }
                    }
                } else if (cmd == null) {
                    cmd = a;
                } else {
                    positional.add(a);
                }
            }
            this.command = cmd;
        }

        private static boolean isValueOption(String key) {
            return switch (key) {
                case "parallel", "max-threads", "shard", "out", "baseline-dir", "scenarios-file",
                        "shards-dir", "expected-shards", "expected-runs", "catalog",
                        "limit", "runs", "count", "seed", "ids",
                        "id", "spec", "class", "class-file", "target-jar", "mode",
                        "idle-timeout", "shuffle-seed", "restart", "fast",
                        "reverts-restart", "adv-restart", "rounds", "swaps", "threads",
                        "dump-patches", "questions", "change-ids", "spec-file", "catalog-out",
                        "controls-out", "controls-for",
                        "split-file" -> true;
                default -> false;
            };
        }

        boolean hasFlag(String name) {
            return flags.contains(name) || "true".equalsIgnoreCase(options.get(name));
        }

        String opt(String name, String def) {
            return options.getOrDefault(name, def);
        }

        int optInt(String name, int def) {
            String v = options.get(name);
            return v != null ? Integer.parseInt(v) : def;
        }

        String pos(int idx, String def) {
            return idx < positional.size() ? positional.get(idx) : def;
        }
    }

    public static void main(String[] args) throws Exception {
        if (args.length < 1) {
            printUsage();
            System.exit(2);
        }
        CliArgs cli = new CliArgs(args);
        if (cli.command == null) {
            printUsage();
            System.exit(2);
        }

        Path root = Path.of(System.getProperty("rotcennoc.root", ".")).toAbsolutePath().normalize();
        if (!Files.exists(root.resolve("verifier").resolve("scenarios.txt"))) {
            if (Files.exists(root.resolve("scenarios.txt"))) {
                root = root.getParent();
            }
        }

        ForgeServerRunner.RunOptions defaults = ForgeServerRunner.RunOptions.defaults();
        int maxThreads = cli.optInt("max-threads", defaults.maxThreads());
        boolean lowPriority = defaults.lowPriority();
        if (cli.hasFlag("low-priority")) {
            lowPriority = true;
        }
        if (cli.hasFlag("no-low-priority")) {
            lowPriority = false;
        }
        boolean pinAffinity = defaults.pinAffinity() && !cli.hasFlag("no-pin-affinity");
        boolean allowLocalFull = cli.hasFlag("allow-local-full");

        VerifierSuiteMain suite = new VerifierSuiteMain(root,
                new ForgeServerRunner.RunOptions(maxThreads, lowPriority, pinAffinity));
        String baselineOpt = cli.opt("baseline-dir", null);
        if (baselineOpt != null && !baselineOpt.isBlank()) {
            suite.setBaselineDirOverride(Path.of(baselineOpt));
        }
        String scenFileOpt = cli.opt("scenarios-file", null);
        if (scenFileOpt != null && !scenFileOpt.isBlank()) {
            suite.setScenariosFileOverride(Path.of(scenFileOpt));
        }
        suite.setSkipModBuild(cli.hasFlag("skip-mod-build"));

        String shardRaw = cli.opt("shard", null);
        ShardMerger.ShardSpec shard = (shardRaw != null && !shardRaw.isBlank()) ? ShardMerger.ShardSpec.parse(shardRaw) : null;
        Path outPath = cli.opt("out", null) != null ? Path.of(cli.opt("out", null)) : null;

        boolean ok = switch (cli.command) {
            case "setup" -> {
                suite.runSetup();
                yield true;
            }
            case "baseline" -> {
                if (outPath != null) {
                    suite.setBaselineDirOverride(outPath);
                }
                suite.runBaseline(true);
                yield true;
            }
            case "determinism" -> {
                int runs = cli.options.containsKey("runs")
                        ? cli.optInt("runs", 20)
                        : Integer.parseInt(cli.pos(0, "20"));
                int parallel = cli.options.containsKey("parallel")
                        ? cli.optInt("parallel", 1)
                        : Integer.parseInt(cli.pos(1, "1"));
                if (shard == null && runs > 1) {
                    requireExplicitLocalFull(allowLocalFull, "determinism (" + runs + " runs)",
                            "Pass --runs 1 or --shard 1/4 for a small local check.");
                }
                if (shard != null) {
                    yield suite.runDeterminismShard(runs, parallel, shard, outPath);
                }
                DeterminismReport rep = suite.runDeterminism(runs, parallel);
                if (outPath != null) {
                    writeJson(outPath, rep);
                }
                yield rep.passed;
            }
            case "patch-reverts" -> {
                Path catalog = Path.of(cli.options.containsKey("catalog")
                        ? cli.opt("catalog", "")
                        : cli.pos(0, suite.verifierDir.resolve("mutations.json").toString()));
                int parallel = cli.options.containsKey("parallel")
                        ? cli.optInt("parallel", 1)
                        : Integer.parseInt(cli.pos(1, "1"));
                int limit = cli.optInt("limit", 0);
                if (shard == null && limit <= 0) {
                    requireExplicitLocalFull(allowLocalFull, "patch-reverts (full catalog)",
                            "Pass --shard 1/4 or --limit 1 for a small local check.");
                }
                if (shard != null) {
                    yield suite.runMutationShard("patch-reverts", catalog, parallel, shard, outPath);
                }
                CatalogReport rep = suite.runMutationCatalog("patch-reverts", catalog, parallel, limit);
                if (outPath != null) {
                    writeJson(outPath, rep);
                }
                yield rep.passed;
            }
            case "adversarial" -> {
                Path catalog = Path.of(cli.options.containsKey("catalog")
                        ? cli.opt("catalog", "")
                        : cli.pos(0, suite.verifierDir.resolve("adversarial-mutations.json").toString()));
                int parallel = cli.options.containsKey("parallel")
                        ? cli.optInt("parallel", 1)
                        : Integer.parseInt(cli.pos(1, "1"));
                int limit = cli.optInt("limit", 0);
                if (shard == null && limit <= 0) {
                    requireExplicitLocalFull(allowLocalFull, "adversarial (full catalog)",
                            "Pass --shard 1/3 or --limit 1 for a small local check.");
                }
                if (shard != null) {
                    yield suite.runMutationShard("adversarial", catalog, parallel, shard, outPath);
                }
                CatalogReport rep = suite.runMutationCatalog("adversarial", catalog, parallel, limit);
                if (outPath != null) {
                    writeJson(outPath, rep);
                }
                yield rep.passed;
            }
            case "random-trace-check" -> {
                int count = cli.options.containsKey("count")
                        ? cli.optInt("count", 100)
                        : Integer.parseInt(cli.pos(0, "100"));
                long seed = cli.options.containsKey("seed")
                        ? Long.parseLong(cli.opt("seed", Long.toString(DEFAULT_SEED)))
                        : Long.parseLong(cli.pos(1, Long.toString(DEFAULT_SEED)));
                RandomCheckReport rep = suite.runRandomTraceCheck(count, seed);
                if (outPath != null) {
                    writeJson(outPath, rep);
                }
                yield rep.passed;
            }
            case "verify-all" -> {
                int runs = cli.options.containsKey("runs")
                        ? cli.optInt("runs", 20)
                        : Integer.parseInt(cli.pos(0, "20"));
                int parallel = cli.options.containsKey("parallel")
                        ? cli.optInt("parallel", 1)
                        : Integer.parseInt(cli.pos(1, "1"));
                requireExplicitLocalFull(allowLocalFull, "verify-all (full Task 03 suite)",
                        "Run on GitHub Actions, or pass --allow-local-full (Gradle: -PallowLocalFull=true).");
                yield suite.runVerifyAll(runs, parallel);
            }
            case "merge-determinism" -> {
                Path shardsDir = Path.of(requireOpt(cli, "shards-dir"));
                int expectedShards = Integer.parseInt(requireOpt(cli, "expected-shards"));
                int expectedRuns = Integer.parseInt(requireOpt(cli, "expected-runs"));
                ShardMerger.MergedDeterminismReport merged = ShardMerger.mergeDeterminism(shardsDir, expectedShards, expectedRuns);
                if (outPath != null) {
                    writeJson(outPath, merged);
                }
                printDeterminismMerge(merged);
                yield merged.passed();
            }
            case "merge-mutations" -> {
                String label = cli.pos(0, null);
                if (label == null || label.isBlank()) {
                    throw new IllegalArgumentException("merge-mutations requires <label> (e.g. patch-reverts or adversarial)");
                }
                Path catalog = Path.of(requireOpt(cli, "catalog"));
                Path shardsDir = Path.of(requireOpt(cli, "shards-dir"));
                int expectedShards = Integer.parseInt(requireOpt(cli, "expected-shards"));
                List<ForgeMutator.MutationSpec> specs = ForgeMutator.loadCatalog(catalog);
                ShardMerger.MergedMutationReport merged = ShardMerger.mergeMutations(label, specs, shardsDir, expectedShards);
                if (outPath != null) {
                    writeJson(outPath, merged);
                }
                printMutationMerge(merged);
                yield merged.passed();
            }
            case "timing-breakdown" -> {
                Path catalog = Path.of(cli.options.containsKey("catalog")
                        ? cli.opt("catalog", "")
                        : cli.pos(0, suite.verifierDir.resolve("mutations.json").toString()));
                String idsCsv = cli.opt("ids", "P01a_s01_onLivingHurt_call,P03_s02_onBlockBreakEvent,P11_s03_ctor3_capNBT,P37_s09_save_ForgeData");
                yield suite.runTimingBreakdown(catalog, idsCsv, outPath);
            }
            case "probe-fast" -> suite.runFastProbe(outPath);
            case "analyze-hunks" -> suite.runAnalyzeHunks(outPath);
            case "analyze-hunks-bytecode" -> suite.runAnalyzeHunksBytecode(cli.optInt("threads", 0), outPath);
            case "daemon" -> {
                String action = cli.pos(0, "status");
                int idleSec = cli.optInt("idle-timeout", 600);
                yield suite.runDaemonCommand(action, idleSec);
            }
            case "check" -> suite.runCheckCommand(cli, outPath);
            case "fast-catalog" -> {
                String label = cli.pos(0, "patch-reverts");
                Path catalog = Path.of(cli.options.containsKey("catalog")
                        ? cli.opt("catalog", "")
                        : cli.pos(1, suite.verifierDir.resolve(
                                "adversarial".equals(label) ? "adversarial-mutations.json" : "mutations.json").toString()));
                FastVerifierEngine.RunMode mode = FastVerifierEngine.RunMode.valueOf(
                        cli.opt("mode", "auto").toUpperCase(Locale.ROOT));
                int limit = cli.optInt("limit", 0);
                Long shuffleSeed = cli.options.containsKey("shuffle-seed")
                        ? Long.parseLong(cli.opt("shuffle-seed", "0")) : null;
                boolean useCoverage = !cli.hasFlag("no-coverage");
                boolean perSpecScenario = cli.hasFlag("per-spec-scenario");
                boolean stripDebug = cli.hasFlag("strip-debug");
                boolean deleteCatalogAfterRead = cli.hasFlag("delete-catalog-after-read");
                yield suite.runFastCatalog(label, catalog, mode, shard, limit, shuffleSeed, useCoverage, perSpecScenario, stripDebug, deleteCatalogAfterRead, outPath);
            }
            case "auto-revert-plan" -> suite.runAutoRevertPlan(cli, outPath);
            case "compare-modes" -> {
                Path restartFile = Path.of(requireOpt(cli, "restart"));
                Path fastFile = Path.of(requireOpt(cli, "fast"));
                yield suite.runCompareModes(restartFile, fastFile, outPath);
            }
            case "shuffle-verify" -> {
                Path revertsRestart = Path.of(requireOpt(cli, "reverts-restart"));
                Path advRestart = Path.of(requireOpt(cli, "adv-restart"));
                int rounds = cli.optInt("rounds", 5);
                long seed = Long.parseLong(cli.opt("seed", Long.toString(DEFAULT_SEED)));
                yield suite.runShuffleVerify(revertsRestart, advRestart, rounds, seed, outPath);
            }
            case "swap-stress" -> {
                int swaps = cli.optInt("swaps", 200);
                yield suite.runSwapStress(swaps, outPath);
            }
            case "revert-fault-test" -> suite.runRevertFaultTest(outPath);
            case "client-setup" -> {
                suite.runClientSetup();
                yield true;
            }
            case "client-probe" -> suite.runClientProbe(outPath);
            case "analyze-client-hunks" -> {
                Path dumpPath = cli.opt("dump-patches", null) != null ? Path.of(cli.opt("dump-patches", null)) : null;
                yield suite.runAnalyzeClientHunks(cli.optInt("threads", 0), outPath, dumpPath);
            }
            case "client-baseline" -> {
                if (outPath != null) {
                    suite.setBaselineDirOverride(outPath);
                }
                suite.runClientBaseline(true);
                yield true;
            }
            case "client-determinism" -> {
                int runs = cli.options.containsKey("runs")
                        ? cli.optInt("runs", 20)
                        : Integer.parseInt(cli.pos(0, "20"));
                int parallel = cli.options.containsKey("parallel")
                        ? cli.optInt("parallel", 1)
                        : Integer.parseInt(cli.pos(1, "1"));
                if (shard == null && runs > 1) {
                    requireExplicitLocalFull(allowLocalFull, "client-determinism (" + runs + " runs)",
                            "Pass --runs 1 or --shard 1/4 for a small local check.");
                }
                if (shard != null) {
                    yield suite.runClientDeterminismShard(runs, parallel, shard, outPath);
                }
                yield suite.runClientDeterminismSingle(runs, parallel, outPath);
            }
            case "client-merge-determinism" -> {
                Path shardsDir = Path.of(requireOpt(cli, "shards-dir"));
                int expectedShards = Integer.parseInt(requireOpt(cli, "expected-shards"));
                int expectedRuns = Integer.parseInt(requireOpt(cli, "expected-runs"));
                ShardMerger.MergedClientDeterminismReport merged =
                        ShardMerger.mergeClientDeterminism(shardsDir, expectedShards, expectedRuns);
                if (outPath != null) {
                    writeJson(outPath, merged);
                }
                printClientDeterminismMerge(merged);
                yield merged.passed();
            }
            case "client-random-trace-check" -> {
                int count = cli.options.containsKey("count")
                        ? cli.optInt("count", 100)
                        : Integer.parseInt(cli.pos(0, "100"));
                long seed = cli.options.containsKey("seed")
                        ? Long.parseLong(cli.opt("seed", Long.toString(DEFAULT_SEED)))
                        : Long.parseLong(cli.pos(1, Long.toString(DEFAULT_SEED)));
                RandomCheckReport rep = suite.runClientRandomTraceCheck(count, seed);
                if (outPath != null) {
                    writeJson(outPath, rep);
                }
                yield rep.passed;
            }
            case "client-patch-reverts" -> {
                Path catalog = Path.of(cli.options.containsKey("catalog")
                        ? cli.opt("catalog", "")
                        : cli.pos(0, suite.verifierDir.resolve("client-mutations.json").toString()));
                int parallel = cli.options.containsKey("parallel")
                        ? cli.optInt("parallel", 1)
                        : Integer.parseInt(cli.pos(1, "1"));
                int limit = cli.optInt("limit", 0);
                if (shard == null && limit <= 0) {
                    requireExplicitLocalFull(allowLocalFull, "client-patch-reverts (full catalog)",
                            "Pass --shard 1/6 or --limit 1 for a small local check.");
                }
                if (shard != null) {
                    yield suite.runClientMutationShard("client-patch-reverts", catalog, parallel, shard, outPath);
                }
                CatalogReport rep = suite.runClientMutationCatalog("client-patch-reverts", catalog, parallel, limit);
                if (outPath != null) {
                    writeJson(outPath, rep);
                }
                yield rep.passed;
            }
            case "client-adversarial" -> {
                Path catalog = Path.of(cli.options.containsKey("catalog")
                        ? cli.opt("catalog", "")
                        : cli.pos(0, suite.verifierDir.resolve("client-adversarial-mutations.json").toString()));
                int parallel = cli.options.containsKey("parallel")
                        ? cli.optInt("parallel", 1)
                        : Integer.parseInt(cli.pos(1, "1"));
                int limit = cli.optInt("limit", 0);
                if (shard == null && limit <= 0) {
                    requireExplicitLocalFull(allowLocalFull, "client-adversarial (full catalog)",
                            "Pass --shard 1/4 or --limit 1 for a small local check.");
                }
                if (shard != null) {
                    yield suite.runClientMutationShard("client-adversarial", catalog, parallel, shard, outPath);
                }
                CatalogReport rep = suite.runClientMutationCatalog("client-adversarial", catalog, parallel, limit);
                if (outPath != null) {
                    writeJson(outPath, rep);
                }
                yield rep.passed;
            }
            case "client-daemon" -> {
                String action = cli.pos(0, "status");
                int idleSec = cli.optInt("idle-timeout", 600);
                yield suite.runClientDaemonCommand(action, idleSec);
            }
            case "client-check" -> suite.runClientCheckCommand(cli, outPath);
            case "client-fast-catalog" -> {
                String label = cli.pos(0, "client-patch-reverts");
                Path catalog = Path.of(cli.options.containsKey("catalog")
                        ? cli.opt("catalog", "")
                        : cli.pos(1, suite.verifierDir.resolve(
                                label.contains("adversarial") ? "client-adversarial-mutations.json" : "client-mutations.json").toString()));
                FastVerifierEngine.RunMode mode = FastVerifierEngine.RunMode.valueOf(
                        cli.opt("mode", "auto").toUpperCase(Locale.ROOT));
                int limit = cli.optInt("limit", 0);
                Long shuffleSeed = cli.options.containsKey("shuffle-seed")
                        ? Long.parseLong(cli.opt("shuffle-seed", "0")) : null;
                boolean useCoverage = !cli.hasFlag("no-coverage");
                yield suite.runClientFastCatalog(label, catalog, mode, shard, limit, shuffleSeed, useCoverage, outPath);
            }
            case "client-revert-fault-test" -> suite.runClientRevertFaultTest(outPath);
            default -> {
                System.err.println("Unknown command: " + cli.command);
                printUsage();
                yield false;
            }
        };
        System.exit(ok ? 0 : 1);
    }

    private static String requireOpt(CliArgs cli, String key) {
        String v = cli.opt(key, null);
        if (v == null || v.isBlank()) {
            throw new IllegalArgumentException("Missing required option --" + key);
        }
        return v;
    }

    private static void requireExplicitLocalFull(boolean allowLocalFull, String taskName, String hint) {
        if (ForgeEnvSetup.isCi() || allowLocalFull) {
            return;
        }
        System.err.println("[BLOCKED] Refusing to start full local run (" + taskName + ") without --allow-local-full (D18).");
        System.err.println("Full checks belong on GitHub Actions. " + hint);
        System.exit(2);
    }

    private static void printUsage() {
        System.err.println("Usage: VerifierSuiteMain <setup|baseline|determinism|patch-reverts|adversarial|"
                + "random-trace-check|verify-all|merge-determinism|merge-mutations> [options...]");
    }

    private static void writeJson(Path outPath, Object obj) throws IOException {
        Path abs = outPath.toAbsolutePath().normalize();
        if (abs.getParent() != null) {
            Files.createDirectories(abs.getParent());
        }
        Files.writeString(abs, PRETTY_GSON.toJson(obj), StandardCharsets.UTF_8);
    }

    private static void printDeterminismMerge(ShardMerger.MergedDeterminismReport r) {
        System.out.printf(Locale.ROOT,
                "[MergeDeterminism] shards=%d/%d runs=%d/%d zeroDiff=%d/%d meanBoot1=%.0fms meanBoot2=%.0fms passed=%s%n",
                r.foundShards(), r.expectedShards(), r.completedRuns(), r.expectedRuns(),
                r.zeroDiffRuns(), r.expectedRuns(), r.meanBoot1Ms(), r.meanBoot2Ms(), r.passed());
        for (String err : r.errors()) {
            System.out.println("  [FAIL] " + err);
        }
    }

    private static void printMutationMerge(ShardMerger.MergedMutationReport r) {
        System.out.printf(Locale.ROOT,
                "[MergeMutations:%s] shards=%d/%d total=%d caught=%d/%d unobs=%d mislabeled=%d errors=%d passed=%s%n",
                r.label(), r.foundShards(), r.expectedShards(), r.total(),
                r.caughtCount(), r.expectedCatchableCount(), r.unobservableCount(),
                r.mislabeledCount(), r.errorCount(), r.passed());
        for (String err : r.errors()) {
            System.out.println("  [FAIL] " + err);
        }
    }

    public void runSetup() throws IOException, InterruptedException {
        env().ensureForgeServerInstalled();
        if (!skipModBuild || !Files.exists(env().testModJar()) || !Files.exists(env().harnessModJar())) {
            env().ensureModsBuilt();
        }
        System.out.println("[Setup] Forge 47.4.32 server & verifier mods ready.");
    }

    public void runClientSetup() throws IOException, InterruptedException {
        env().ensureForgeServerInstalled();
        env().ensureForgeClientInstalled();
        if (!skipModBuild || !Files.exists(env().testModJar()) || !Files.exists(env().harnessModJar())) {
            env().ensureModsBuilt();
        }
        System.out.println("[ClientSetup] Forge 47.4.32 client, MC client libs/natives/assets & verifier mods ready.");
    }

    public boolean runClientProbe(Path outPath) throws Exception {
        runClientSetup();
        Path workDir = env().cacheDir().resolve("probe-client").resolve("run");
        Path probeOut = env().cacheDir().resolve("probe-client").resolve("out");
        List<String> extra = List.of(
                "-Drotcennoc.verifier.client.probe.forgeClientJar=" + env().forgeClientJar().toAbsolutePath()
        );
        ForgeClientRunner.ClientRunResult res = clientRunner().runWithAgent(
                workDir, probeOut, DEFAULT_SEED, "forge-client-probe", "probe", List.of("all"), extra);
        Path reportFile = probeOut.resolve("client-probe-report.json");
        if (res.exitCode() != 0 || !Files.exists(reportFile)) {
            System.err.println("[ClientProbe] Failed: exit=" + res.exitCode() + ", wallMs=" + res.wallMs()
                    + ", log=" + res.logFile());
            if (Files.exists(res.logFile())) {
                String logText = Files.readString(res.logFile(), StandardCharsets.UTF_8);
                System.err.println(logText.substring(Math.max(0, logText.length() - 6000)));
            }
            return false;
        }
        String text = Files.readString(reportFile, StandardCharsets.UTF_8);
        System.out.println("=== CLIENT VERIFIER PROBE REPORT (wall=" + res.wallMs() + "ms) ===");
        System.out.println(text);
        if (outPath != null) {
            Path abs = outPath.toAbsolutePath().normalize();
            if (abs.getParent() != null) {
                Files.createDirectories(abs.getParent());
            }
            Files.writeString(abs, text, StandardCharsets.UTF_8);
        }
        JsonObject obj = com.google.gson.JsonParser.parseString(text).getAsJsonObject();
        return obj.has("passed") && obj.get("passed").getAsBoolean();
    }

    public boolean runAnalyzeClientHunks(int threads, Path outPath, Path dumpPath) throws Exception {
        runClientSetup();
        HunkAnalyzer.ClientHunkAnalysisReport rep = HunkAnalyzer.analyzeClientHunks(env(), threads, dumpPath);
        System.out.printf(Locale.ROOT,
                "[ClientHunks] total=%d server=%d clientOnly=%d (files=%d, compiled=%d, uncompiled=%d) elapsed=%dms%n",
                rep.totalForgeHunks(), rep.serverHunks(), rep.clientOnlyHunks(), rep.clientPatchFiles(),
                rep.compiledClientClasses(), rep.uncompiledClientClasses(), rep.elapsedMs());
        System.out.println("  swapCounts:          " + rep.swapCounts());
        System.out.println("  mustRestartByReason: " + rep.mustRestartByReason());
        System.out.println("  checkModeCounts:     " + rep.checkModeCounts());
        System.out.println("  checkRuleCounts:     " + rep.checkRuleCounts());
        System.out.println("  byPackageCounts:     " + rep.byPackageCounts());
        if (outPath != null) {
            writeJson(outPath, rep);
        }
        return rep.totalForgeHunks() == 1938 && rep.clientOnlyHunks() == 535;
    }

    public Path clientBaselineDir() {
        return baselineDirOverride != null ? baselineDirOverride : env().cacheDir().resolve("client-baseline-traces");
    }

    private List<String> readClientScenarioList() throws IOException {
        return Files.readAllLines(clientScenariosFile, StandardCharsets.UTF_8).stream()
                .map(String::strip)
                .filter(s -> !s.isEmpty() && !s.startsWith("#"))
                .toList();
    }

    public ForgeClientRunner.ClientRunResult runClientBaseline(boolean force)
            throws IOException, InterruptedException {
        runClientSetup();
        List<String> scenarios = readClientScenarioList();
        Path baseTraces = clientBaselineDir();
        if (!force && allTracesExist(baseTraces, scenarios)) {
            System.out.println("[ClientBaseline] Reusing existing client baseline at " + baseTraces);
            return null;
        }
        Path workDir = env().cacheDir().resolve("runs-client").resolve("baseline");
        System.out.println("[ClientBaseline] Running clean Forge 47.4.32 client baseline (" + scenarios.size() + " scenarios)...");
        ForgeClientRunner.ClientRunResult res = clientRunner().run(
                workDir, baseTraces, DEFAULT_SEED, "forge-client", "main", scenarios, null, null, null);
        if (res.exitCode() != 0) {
            if (Files.exists(res.logFile())) {
                String logText = Files.readString(res.logFile(), StandardCharsets.UTF_8);
                System.err.println(logText.substring(Math.max(0, logText.length() - 6000)));
            }
            throw new IllegalStateException("Client baseline Forge run failed: exit=" + res.exitCode()
                    + " log=" + res.logFile());
        }
        for (String s : scenarios) {
            try {
                Trace t = TraceReader.read(baseTraces.resolve(s + ".jsonl"));
                if (t.status() != Trace.Status.COMPLETED || t.entries().isEmpty()) {
                    throw new IllegalStateException("Client baseline scenario " + s + " unusable: status="
                            + t.status() + " entries=" + t.entries().size() + " error=" + t.error());
                }
            } catch (TraceFormatException e) {
                throw new IllegalStateException("Client baseline scenario " + s + " malformed: " + e.getMessage(), e);
            }
        }
        System.out.printf(Locale.ROOT,
                "[ClientBaseline] Done: wall=%dms (startup=%.0fms, scenarios=%.0fms, shutdown=%.0fms) scenarios=%s%n",
                res.wallMs(), res.startupMs(), res.scenariosMs(), res.shutdownMs(), res.scenarioMs());
        return res;
    }

    public boolean runClientDeterminismShard(int totalRuns, int parallel, ShardMerger.ShardSpec shard, Path outPath)
            throws Exception {
        int threads = clampParallel(parallel);
        runClientBaseline(false);
        List<String> scenarios = readClientScenarioList();
        Path baseTraces = clientBaselineDir();

        List<Integer> allRuns = new ArrayList<>();
        for (int i = 1; i <= totalRuns; i++) {
            allRuns.add(i);
        }
        List<Integer> assigned = shard.select(allRuns);
        System.out.printf(Locale.ROOT,
                "[ClientDeterminism shard %d/%d] Running %d/%d client runs (parallel=%d): %s%n",
                shard.index(), shard.total(), assigned.size(), totalRuns, threads, assigned);

        List<ShardMerger.ClientDeterminismRunOutcome> outcomes =
                executeClientDeterminismRuns(assigned, threads, scenarios, baseTraces);
        Path target = outPath != null
                ? outPath
                : env().cacheDir().resolve("shards").resolve("client-determinism").resolve(shard.fileName());
        ShardMerger.writeClientDeterminismShard(target,
                new ShardMerger.ClientDeterminismShardFile(1, shard.index(), shard.total(), totalRuns, assigned, outcomes));
        System.out.println("[ClientDeterminism shard " + shard.index() + "/" + shard.total() + "] Wrote " + target);
        return outcomes.stream().allMatch(r -> r.passed() && r.exitCode() == 0);
    }

    public boolean runClientDeterminismSingle(int runs, int parallel, Path outPath) throws Exception {
        int threads = clampParallel(parallel);
        runClientBaseline(baselineDirOverride == null);
        List<String> scenarios = readClientScenarioList();
        Path baseTraces = clientBaselineDir();
        List<Integer> runIndices = new ArrayList<>();
        for (int i = 1; i <= runs; i++) {
            runIndices.add(i);
        }
        List<ShardMerger.ClientDeterminismRunOutcome> outcomes =
                executeClientDeterminismRuns(runIndices, threads, scenarios, baseTraces);
        Path tmpDir = env().cacheDir().resolve("shards").resolve("client-determinism-local");
        ForgeServerRunner.deleteTree(tmpDir);
        ShardMerger.writeClientDeterminismShard(tmpDir.resolve(ShardMerger.shardFileName(1, 1)),
                new ShardMerger.ClientDeterminismShardFile(1, 1, 1, runs, runIndices, outcomes));
        ShardMerger.MergedClientDeterminismReport merged = ShardMerger.mergeClientDeterminism(tmpDir, 1, runs);
        if (outPath != null) {
            writeJson(outPath, merged);
        }
        printClientDeterminismMerge(merged);
        return merged.passed();
    }

    private List<ShardMerger.ClientDeterminismRunOutcome> executeClientDeterminismRuns(
            List<Integer> runIndices, int threads, List<String> scenarios, Path baseTraces) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        List<Future<ShardMerger.ClientDeterminismRunOutcome>> futures = new ArrayList<>();
        for (int runIdx : runIndices) {
            futures.add(pool.submit(() -> {
                Path work = env().cacheDir().resolve("runs-client").resolve("det-" + runIdx);
                Path traces = env().cacheDir().resolve("traces-client-det").resolve("run-" + runIdx);
                ForgeClientRunner.ClientRunResult res = clientRunner().run(
                        work, traces, DEFAULT_SEED, "forge-client", "main", scenarios, null, null, null);
                List<Verdict> verdicts = CompareMain.run(clientScenariosFile, baseTraces, res.traceDir(), clientRulesFile);
                int code = CompareMain.exitCode(verdicts);
                ScreenshotComparator.DirectoryDiffReport shots =
                        ScreenshotComparator.compareTraceDirectories(scenarios, baseTraces, res.traceDir());
                if (code == 0 && res.exitCode() == 0 && shots.allExact()) {
                    System.out.printf(Locale.ROOT,
                            "[ClientDeterminism] Run %02d: PASS (0 diffs, screenshots=%d/%d exact maxChDiff=%d, wall=%dms)%n",
                            runIdx, shots.exactMatches(), shots.totalScreenshots(), shots.maxChannelDiff(), res.wallMs());
                    return new ShardMerger.ClientDeterminismRunOutcome(
                            runIdx, true, code, res.wallMs(), res.startupMs(), res.scenariosMs(), res.shutdownMs(),
                            res.scenarioMs(), shots, "");
                } else {
                    StringBuilder sb = new StringBuilder("Run " + runIdx + " procExit=" + res.exitCode()
                            + " cmpExit=" + code + " shotsExact=" + shots.exactMatches() + "/" + shots.totalScreenshots()
                            + " maxChDiff=" + shots.maxChannelDiff() + ":");
                    for (Verdict v : verdicts) {
                        if (v.outcome() != Verdict.Outcome.PASS) {
                            sb.append(" ").append(v.scenario()).append("[").append(v.cause()).append("]=")
                                    .append(v.detail().replace('\n', ' '));
                        }
                    }
                    String msg = sb.toString();
                    System.out.println("[ClientDeterminism] Run " + runIdx + ": FAIL - " + msg);
                    return new ShardMerger.ClientDeterminismRunOutcome(
                            runIdx, false, code != 0 ? code : (res.exitCode() != 0 ? res.exitCode() : 1),
                            res.wallMs(), res.startupMs(), res.scenariosMs(), res.shutdownMs(),
                            res.scenarioMs(), shots, msg);
                }
            }));
        }
        List<ShardMerger.ClientDeterminismRunOutcome> outcomes = new ArrayList<>();
        try {
            for (Future<ShardMerger.ClientDeterminismRunOutcome> f : futures) {
                outcomes.add(f.get());
            }
        } finally {
            pool.shutdownNow();
        }
        return outcomes;
    }

    private static void printClientDeterminismMerge(ShardMerger.MergedClientDeterminismReport r) {
        System.out.printf(Locale.ROOT,
                "[ClientMergeDeterminism] shards=%d/%d runs=%d/%d zeroDiff=%d/%d meanWall=%.0fms (startup=%.0fms scens=%.0fms) passed=%s%n",
                r.foundShards(), r.expectedShards(), r.completedRuns(), r.expectedRuns(),
                r.zeroDiffRuns(), r.expectedRuns(), r.meanWallMs(), r.meanStartupMs(), r.meanScenariosMs(), r.passed());
        if (r.screenshotSummary() != null) {
            ShardMerger.ScreenshotAggregate sa = r.screenshotSummary();
            System.out.printf(Locale.ROOT,
                    "[ClientMergeDeterminism] Screenshots: %d/%d exact, maxChannelDiff=%d, maxPixelDiffRatio=%.6f, maxMeanAbsError=%.6f%n",
                    sa.exactMatches(), sa.totalComparisons(), sa.maxChannelDiff(),
                    sa.maxPixelDiffRatio(), sa.maxMeanAbsChannelError());
            sa.perShotMaxChannelDiff().forEach((k, v) -> System.out.printf(Locale.ROOT,
                    "  [Shot] %-48s maxChDiff=%d maxMeanAbsErr=%.6f%n",
                    k, v, sa.perShotMaxMeanAbsError().getOrDefault(k, 0.0)));
        }
        if (r.meanScenarioMs() != null) {
            r.meanScenarioMs().forEach((s, mean) -> System.out.printf(Locale.ROOT,
                    "  [Scen] %-32s mean=%7.2fms  max=%7.2fms%n",
                    s, mean, r.maxScenarioMs().getOrDefault(s, 0.0)));
        }
        for (String err : r.errors()) {
            System.out.println("  [FAIL] " + err);
        }
    }

    public RandomCheckReport runClientRandomTraceCheck(int count, long seed) throws Exception {
        if (baselineDirOverride == null || !allTracesExist(clientBaselineDir(), readClientScenarioList())) {
            runClientBaseline(false);
        }
        return runRandomTraceCheckFor(readClientScenarioList(), clientBaselineDir(), clientRulesFile, count, seed);
    }

    public boolean runClientMutationShard(String label, Path catalogFile, int parallel,
                                          ShardMerger.ShardSpec shard, Path outPath) throws Exception {
        int threads = clampParallel(parallel);
        runClientBaseline(false);
        List<ForgeMutator.MutationSpec> allSpecs = ForgeMutator.loadCatalog(catalogFile);
        List<ForgeMutator.MutationSpec> assignedSpecs = shard.select(allSpecs);
        List<String> assignedIds = assignedSpecs.stream().map(ForgeMutator.MutationSpec::id).toList();

        System.out.printf(Locale.ROOT,
                "[%s shard %d/%d] Running %d/%d client mutations from %s (parallel=%d)...%n",
                label, shard.index(), shard.total(), assignedSpecs.size(), allSpecs.size(),
                catalogFile.getFileName(), threads);

        CatalogReport rep = executeClientMutationList(label, assignedSpecs, threads);
        Path target = outPath != null
                ? outPath
                : env().cacheDir().resolve("shards").resolve(label).resolve(shard.fileName());
        ShardMerger.writeMutationShard(target,
                new ShardMerger.MutationShardFile(1, label, shard.index(), shard.total(), allSpecs.size(), assignedIds, rep.outcomes()));
        System.out.println("[" + label + " shard " + shard.index() + "/" + shard.total() + "] Wrote " + target);
        return rep.passed();
    }

    public CatalogReport runClientMutationCatalog(String label, Path catalogFile, int parallel, int limit)
            throws Exception {
        int threads = clampParallel(parallel);
        runClientBaseline(false);
        List<ForgeMutator.MutationSpec> specs = ForgeMutator.loadCatalog(catalogFile);
        if (limit > 0 && limit < specs.size()) {
            specs = specs.subList(0, limit);
        }
        System.out.printf(Locale.ROOT, "[%s] Running %d client mutations from %s (parallel=%d)...%n",
                label, specs.size(), catalogFile.getFileName(), threads);
        return executeClientMutationList(label, specs, threads);
    }

    private static final Set<String> SLOW_CLIENT_SCENARIOS = Set.of(
            "c09_model_bakery_bake",
            "c14_client_network"
    );

    private CatalogReport executeClientMutationList(String label, List<ForgeMutator.MutationSpec> specs, int threads)
            throws Exception {
        long t0 = System.nanoTime();
        ForgeMutator mutator = ForgeMutator.forClient(env());
        List<String> allScenarios = readClientScenarioList();

        ExecutorService pool = Executors.newFixedThreadPool(threads);
        List<Future<MutationOutcome>> futures = new ArrayList<>();
        for (ForgeMutator.MutationSpec spec : specs) {
            Callable<MutationOutcome> task = () -> executeSingleClientMutation(label, mutator, spec, allScenarios);
            futures.add(pool.submit(task));
        }

        List<MutationOutcome> outcomes = new ArrayList<>();
        try {
            for (Future<MutationOutcome> f : futures) {
                MutationOutcome mo = f.get();
                outcomes.add(mo);
                System.out.printf(Locale.ROOT, "[%s] %-38s %-28s -> %-7s [%-13s] ok=%s%n",
                        label, mo.id(), mo.scenario(), mo.outcome(), mo.cause(), mo.ok());
            }
        } finally {
            pool.shutdownNow();
        }
        long wallMs = (System.nanoTime() - t0) / 1_000_000L;

        int catchable = 0;
        int caught = 0;
        int unobs = 0;
        int mislabeled = 0;
        boolean allOk = true;
        for (MutationOutcome mo : outcomes) {
            if ("ERROR".equals(mo.outcome())) {
                allOk = false;
            }
            if (mo.expectedCatchable()) {
                catchable++;
                if (mo.ok()) caught++;
                else allOk = false;
            } else {
                unobs++;
                if (!mo.ok()) {
                    mislabeled++;
                    allOk = false;
                }
            }
        }
        double perMin = wallMs > 0 ? (outcomes.size() * 60_000.0 / wallMs) : 0.0;
        System.out.printf(Locale.ROOT,
                "[%s] Summary: %d/%d catchable caught, %d unobservable (%d mislabeled), wall=%.1fs (%.2f mutations/min), passed=%s%n",
                label, caught, catchable, unobs, mislabeled, wallMs / 1000.0, perMin, allOk);
        return new CatalogReport(allOk, label, specs.size(), catchable, caught, unobs, mislabeled, wallMs, outcomes);
    }

    private MutationOutcome executeSingleClientMutation(String label, ForgeMutator mutator,
                                                        ForgeMutator.MutationSpec spec, List<String> allScenarios) {
        try {
            Path mutBase = env().cacheDir().resolve("mutations-client").resolve(label).resolve(spec.id());
            ForgeServerRunner.deleteTree(mutBase);
            ForgeMutator.MutatedBuild built = mutator.build(spec, mutBase.resolve("build"));

            List<String> targetScenarios;
            if ("all".equalsIgnoreCase(spec.scenario())) {
                targetScenarios = allScenarios;
            } else {
                targetScenarios = allScenarios.stream()
                        .filter(s -> !SLOW_CLIENT_SCENARIOS.contains(s) || s.equals(spec.scenario()))
                        .toList();
            }

            Path workDir = mutBase.resolve("run");
            Path actualTraces = mutBase.resolve("traces");
            clientRunner().run(workDir, actualTraces, DEFAULT_SEED, "mutated-forge-client",
                    "main", targetScenarios, built.mutatedServerJar(), built.mutatedUniversalJar(), null);

            Path cmpDir = mutBase.resolve("cmp");
            Path forgeSub = cmpDir.resolve("forge");
            Files.createDirectories(forgeSub);
            Path scenListFile = cmpDir.resolve("scenarios.txt");
            Files.writeString(scenListFile, String.join("\n", targetScenarios) + "\n", StandardCharsets.UTF_8);
            for (String s : targetScenarios) {
                Files.copy(clientBaselineDir().resolve(s + ".jsonl"), forgeSub.resolve(s + ".jsonl"),
                        StandardCopyOption.REPLACE_EXISTING);
            }

            List<Verdict> verdicts = CompareMain.run(scenListFile, forgeSub, actualTraces, clientRulesFile);
            int code = CompareMain.exitCode(verdicts);

            Verdict chosen = null;
            for (Verdict v : verdicts) {
                if (v.scenario().equals(spec.scenario()) && v.outcome() == Verdict.Outcome.FAIL) {
                    chosen = v;
                    break;
                }
            }
            if (chosen == null) {
                for (Verdict v : verdicts) {
                    if (v.outcome() != Verdict.Outcome.PASS) {
                        chosen = v;
                        break;
                    }
                }
            }
            if (chosen == null) {
                chosen = Verdict.pass(spec.scenario());
            }

            boolean caught = (code == 1)
                    && chosen.outcome() == Verdict.Outcome.FAIL
                    && REAL_DIFF_CAUSES.contains(chosen.cause());
            boolean ok = spec.expectedCatchable() ? caught : !caught;
            String firstLine = chosen.detail().isEmpty() ? "" : chosen.detail().split("\n", 2)[0];
            return new MutationOutcome(spec.id(), spec.scenario(), spec.category(),
                    spec.expectedCatchable(), chosen.outcome().name(), chosen.cause().name(), firstLine, ok);
        } catch (Exception e) {
            return new MutationOutcome(spec.id(), spec.scenario(), spec.category(),
                    spec.expectedCatchable(), "ERROR", "MUTATOR_EXCEPTION", e.toString(), false);
        }
    }

    public Path baselineDir() {
        return baselineDirOverride != null ? baselineDirOverride : env().cacheDir().resolve("baseline-traces");
    }

    public ForgeServerRunner.RunResult runBaseline(boolean force) throws IOException, InterruptedException {
        env().ensureForgeServerInstalled();
        env().ensureModsBuilt();
        List<String> scenarios = readScenarioList();
        Path baseTraces = baselineDir();
        if (!force && allTracesExist(baseTraces, scenarios)) {
            System.out.println("[Baseline] Reusing existing baseline at " + baseTraces);
            return null;
        }
        Path workDir = env().cacheDir().resolve("runs").resolve("baseline");
        System.out.println("[Baseline] Running clean Forge 47.4.32 baseline (" + scenarios.size() + " scenarios)...");
        ForgeServerRunner.RunResult res = runner().run(workDir, baseTraces, DEFAULT_SEED, "forge-server",
                scenarios, null, null);
        if (res.boot1Exit() != 0 || res.boot2Exit() != 0) {
            throw new IllegalStateException("Baseline Forge run failed: boot1=" + res.boot1Exit()
                    + " boot2=" + res.boot2Exit() + " logs: " + res.boot1Log() + ", " + res.boot2Log());
        }
        for (String s : scenarios) {
            try {
                Trace t = TraceReader.read(baseTraces.resolve(s + ".jsonl"));
                if (t.status() != Trace.Status.COMPLETED || t.entries().isEmpty()) {
                    throw new IllegalStateException("Baseline scenario " + s + " unusable: status=" + t.status()
                            + " entries=" + t.entries().size() + " error=" + t.error());
                }
            } catch (TraceFormatException e) {
                throw new IllegalStateException("Baseline scenario " + s + " malformed: " + e.getMessage(), e);
            }
        }
        System.out.printf(Locale.ROOT, "[Baseline] Done: boot1=%dms, boot2=%dms, scenarios=%s%n",
                res.boot1WallMs(), res.boot2WallMs(), res.scenarioMs());
        return res;
    }

    public record DeterminismReport(
            boolean passed,
            int runs,
            int zeroDiffRuns,
            double meanBoot1Ms,
            double meanBoot2Ms,
            Map<String, Double> meanScenarioMs,
            Map<String, Double> maxScenarioMs,
            List<String> failures
    ) {
    }

    public boolean runDeterminismShard(int totalRuns, int parallel, ShardMerger.ShardSpec shard, Path outPath)
            throws Exception {
        int threads = clampParallel(parallel);
        runBaseline(false);
        List<String> scenarios = readScenarioList();
        Path baseTraces = baselineDir();

        List<Integer> allRuns = new ArrayList<>();
        for (int i = 1; i <= totalRuns; i++) {
            allRuns.add(i);
        }
        List<Integer> assigned = shard.select(allRuns);
        System.out.printf(Locale.ROOT, "[Determinism shard %d/%d] Running %d/%d runs (parallel=%d, maxThreads=%d, lowPriority=%s): %s%n",
                shard.index(), shard.total(), assigned.size(), totalRuns, threads,
                runOptions.maxThreads(), runOptions.lowPriority(), assigned);

        List<ShardMerger.DeterminismRunOutcome> outcomes = executeDeterminismRuns(assigned, threads, scenarios, baseTraces);
        Path target = outPath != null
                ? outPath
                : env().cacheDir().resolve("shards").resolve("determinism").resolve(shard.fileName());
        ShardMerger.writeDeterminismShard(target,
                new ShardMerger.DeterminismShardFile(1, shard.index(), shard.total(), totalRuns, assigned, outcomes));
        System.out.println("[Determinism shard " + shard.index() + "/" + shard.total() + "] Wrote " + target);
        return outcomes.stream().allMatch(r -> r.passed() && r.exitCode() == 0);
    }

    public DeterminismReport runDeterminism(int runs, int parallel) throws Exception {
        int threads = clampParallel(parallel);
        runBaseline(baselineDirOverride == null);
        List<String> scenarios = readScenarioList();
        Path baseTraces = baselineDir();

        List<Integer> runIndices = new ArrayList<>();
        for (int i = 1; i <= runs; i++) {
            runIndices.add(i);
        }
        System.out.printf(Locale.ROOT, "[Determinism] Running %d consecutive Forge runs (parallel=%d, maxThreads=%d, lowPriority=%s)...%n",
                runs, threads, runOptions.maxThreads(), runOptions.lowPriority());

        List<ShardMerger.DeterminismRunOutcome> outcomes = executeDeterminismRuns(runIndices, threads, scenarios, baseTraces);

        int zeroDiff = 0;
        List<String> failures = new ArrayList<>();
        List<Long> boot1List = new ArrayList<>();
        List<Long> boot2List = new ArrayList<>();
        Map<String, List<Double>> scenarioTimings = new LinkedHashMap<>();
        for (String s : scenarios) {
            scenarioTimings.put(s, new ArrayList<>());
        }
        for (ShardMerger.DeterminismRunOutcome r : outcomes) {
            boot1List.add(r.boot1WallMs());
            boot2List.add(r.boot2WallMs());
            r.scenarioMs().forEach((k, v) -> scenarioTimings.computeIfAbsent(k, x -> new ArrayList<>()).add(v));
            if (r.passed() && r.exitCode() == 0) {
                zeroDiff++;
            } else {
                failures.add(r.failure());
            }
        }

        Map<String, Double> meanScen = new LinkedHashMap<>();
        Map<String, Double> maxScen = new LinkedHashMap<>();
        for (Map.Entry<String, List<Double>> e : scenarioTimings.entrySet()) {
            List<Double> vals = e.getValue();
            double sum = 0;
            double max = 0;
            for (double v : vals) {
                sum += v;
                if (v > max) {
                    max = v;
                }
            }
            meanScen.put(e.getKey(), vals.isEmpty() ? 0.0 : sum / vals.size());
            maxScen.put(e.getKey(), max);
        }
        double meanB1 = boot1List.stream().mapToLong(Long::longValue).average().orElse(0.0);
        double meanB2 = boot2List.stream().mapToLong(Long::longValue).average().orElse(0.0);
        boolean passed = zeroDiff == runs && failures.isEmpty();
        System.out.printf(Locale.ROOT, "[Determinism] Result: %d/%d zero-diff (mean boot1=%.0fms, mean boot2=%.0fms)%n",
                zeroDiff, runs, meanB1, meanB2);
        for (String s : scenarios) {
            System.out.printf(Locale.ROOT, "[Determinism]   %-32s mean=%7.2fms  max=%7.2fms%n",
                    s, meanScen.getOrDefault(s, 0.0), maxScen.getOrDefault(s, 0.0));
        }
        return new DeterminismReport(passed, runs, zeroDiff, meanB1, meanB2, meanScen, maxScen, failures);
    }

    private List<ShardMerger.DeterminismRunOutcome> executeDeterminismRuns(
            List<Integer> runIndices, int threads, List<String> scenarios, Path baseTraces) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        List<Future<ShardMerger.DeterminismRunOutcome>> futures = new ArrayList<>();
        for (int runIdx : runIndices) {
            futures.add(pool.submit(() -> {
                Path work = env().cacheDir().resolve("runs").resolve("det-" + runIdx);
                Path traces = env().cacheDir().resolve("traces-det").resolve("run-" + runIdx);
                ForgeServerRunner.RunResult res = runner().run(work, traces, DEFAULT_SEED, "forge-server", scenarios, null, null);
                List<Verdict> verdicts = CompareMain.run(scenariosFile, baseTraces, res.traceDir(), rulesFile);
                int code = CompareMain.exitCode(verdicts);
                if (code == 0) {
                    System.out.printf(Locale.ROOT, "[Determinism] Run %02d: PASS (0 diffs, boot1=%dms, boot2=%dms)%n",
                            runIdx, res.boot1WallMs(), res.boot2WallMs());
                    return new ShardMerger.DeterminismRunOutcome(
                            runIdx, true, code, res.boot1WallMs(), res.boot2WallMs(), res.scenarioMs(), "");
                } else {
                    StringBuilder sb = new StringBuilder("Run " + runIdx + " exit=" + code + ":");
                    for (Verdict v : verdicts) {
                        if (v.outcome() != Verdict.Outcome.PASS) {
                            sb.append(" ").append(v.scenario()).append("[").append(v.cause()).append("]=")
                                    .append(v.detail().replace('\n', ' '));
                        }
                    }
                    String msg = sb.toString();
                    System.out.println("[Determinism] Run " + runIdx + ": FAIL - " + msg);
                    return new ShardMerger.DeterminismRunOutcome(
                            runIdx, false, code, res.boot1WallMs(), res.boot2WallMs(), res.scenarioMs(), msg);
                }
            }));
        }
        List<ShardMerger.DeterminismRunOutcome> outcomes = new ArrayList<>();
        try {
            for (Future<ShardMerger.DeterminismRunOutcome> f : futures) {
                outcomes.add(f.get());
            }
        } finally {
            pool.shutdownNow();
        }
        return outcomes;
    }

    public record MutationOutcome(
            String id,
            String scenario,
            String category,
            boolean expectedCatchable,
            String outcome,
            String cause,
            String firstDiff,
            boolean ok
    ) {
    }

    public record CatalogReport(
            boolean passed,
            String name,
            int total,
            int expectedCatchableCount,
            int caughtCount,
            int unobservableCount,
            int mislabeledCount,
            long wallMs,
            List<MutationOutcome> outcomes
    ) {
    }

    public boolean runMutationShard(String label, Path catalogFile, int parallel,
                                    ShardMerger.ShardSpec shard, Path outPath) throws Exception {
        int threads = clampParallel(parallel);
        runBaseline(false);
        List<ForgeMutator.MutationSpec> allSpecs = ForgeMutator.loadCatalog(catalogFile);
        List<ForgeMutator.MutationSpec> assignedSpecs = shard.select(allSpecs);
        List<String> assignedIds = assignedSpecs.stream().map(ForgeMutator.MutationSpec::id).toList();

        System.out.printf(Locale.ROOT, "[%s shard %d/%d] Running %d/%d mutations from %s (parallel=%d, maxThreads=%d, lowPriority=%s)...%n",
                label, shard.index(), shard.total(), assignedSpecs.size(), allSpecs.size(),
                catalogFile.getFileName(), threads, runOptions.maxThreads(), runOptions.lowPriority());

        CatalogReport rep = executeMutationList(label, assignedSpecs, threads);
        Path target = outPath != null
                ? outPath
                : env().cacheDir().resolve("shards").resolve(label).resolve(shard.fileName());
        ShardMerger.writeMutationShard(target,
                new ShardMerger.MutationShardFile(1, label, shard.index(), shard.total(), allSpecs.size(), assignedIds, rep.outcomes()));
        System.out.println("[" + label + " shard " + shard.index() + "/" + shard.total() + "] Wrote " + target);
        return rep.passed();
    }

    public CatalogReport runMutationCatalog(String label, Path catalogFile, int parallel, int limit) throws Exception {
        int threads = clampParallel(parallel);
        runBaseline(false);
        List<ForgeMutator.MutationSpec> specs = ForgeMutator.loadCatalog(catalogFile);
        if (limit > 0 && limit < specs.size()) {
            specs = specs.subList(0, limit);
        }
        System.out.printf(Locale.ROOT, "[%s] Running %d mutations from %s (parallel=%d, maxThreads=%d, lowPriority=%s)...%n",
                label, specs.size(), catalogFile.getFileName(), threads, runOptions.maxThreads(), runOptions.lowPriority());
        return executeMutationList(label, specs, threads);
    }

    private CatalogReport executeMutationList(String label, List<ForgeMutator.MutationSpec> specs, int threads)
            throws Exception {
        long t0 = System.nanoTime();
        ForgeMutator mutator = new ForgeMutator(env());
        List<String> allScenarios = readScenarioList();
        List<String> singleBootScenarios = allScenarios.stream().filter(s -> !SAVE_RELOAD.equals(s)).toList();

        ExecutorService pool = Executors.newFixedThreadPool(threads);
        List<Future<MutationOutcome>> futures = new ArrayList<>();
        for (ForgeMutator.MutationSpec spec : specs) {
            Callable<MutationOutcome> task = () -> executeSingleMutation(label, mutator, spec, allScenarios, singleBootScenarios);
            futures.add(pool.submit(task));
        }

        List<MutationOutcome> outcomes = new ArrayList<>();
        try {
            for (Future<MutationOutcome> f : futures) {
                MutationOutcome mo = f.get();
                outcomes.add(mo);
                System.out.printf(Locale.ROOT, "[%s] %-36s %-28s -> %-7s [%-13s] ok=%s%n",
                        label, mo.id(), mo.scenario(), mo.outcome(), mo.cause(), mo.ok());
            }
        } finally {
            pool.shutdownNow();
        }
        long wallMs = (System.nanoTime() - t0) / 1_000_000L;

        int catchable = 0;
        int caught = 0;
        int unobs = 0;
        int mislabeled = 0;
        boolean allOk = true;
        for (MutationOutcome mo : outcomes) {
            if ("ERROR".equals(mo.outcome())) {
                allOk = false;
            }
            if (mo.expectedCatchable()) {
                catchable++;
                if (mo.ok()) {
                    caught++;
                } else {
                    allOk = false;
                }
            } else {
                unobs++;
                if (!mo.ok()) {
                    mislabeled++;
                    allOk = false;
                }
            }
        }
        double perMin = wallMs > 0 ? (outcomes.size() * 60_000.0 / wallMs) : 0.0;
        System.out.printf(Locale.ROOT,
                "[%s] Summary: %d/%d catchable caught, %d unobservable (%d mislabeled), wall=%.1fs (%.2f mutations/min), passed=%s%n",
                label, caught, catchable, unobs, mislabeled, wallMs / 1000.0, perMin, allOk);
        return new CatalogReport(allOk, label, specs.size(), catchable, caught, unobs, mislabeled, wallMs, outcomes);
    }

    private MutationOutcome executeSingleMutation(String label, ForgeMutator mutator, ForgeMutator.MutationSpec spec,
                                                  List<String> allScenarios, List<String> singleBootScenarios) {
        try {
            Path mutBase = env().cacheDir().resolve("mutations").resolve(label).resolve(spec.id());
            ForgeServerRunner.deleteTree(mutBase);
            ForgeMutator.MutatedBuild built = mutator.build(spec, mutBase.resolve("build"));

            boolean needsReload = SAVE_RELOAD.equals(spec.scenario()) || "all".equalsIgnoreCase(spec.scenario());
            List<String> targetScenarios = needsReload ? allScenarios : singleBootScenarios;

            Path workDir = mutBase.resolve("run");
            Path actualTraces = mutBase.resolve("traces");
            runner().run(workDir, actualTraces, DEFAULT_SEED, "mutated-forge",
                    targetScenarios, built.mutatedServerJar(), built.mutatedUniversalJar());

            Path cmpDir = mutBase.resolve("cmp");
            Path forgeSub = cmpDir.resolve("forge");
            Files.createDirectories(forgeSub);
            Path scenListFile = cmpDir.resolve("scenarios.txt");
            Files.writeString(scenListFile, String.join("\n", targetScenarios) + "\n", StandardCharsets.UTF_8);
            for (String s : targetScenarios) {
                Files.copy(baselineDir().resolve(s + ".jsonl"), forgeSub.resolve(s + ".jsonl"),
                        StandardCopyOption.REPLACE_EXISTING);
            }

            List<Verdict> verdicts = CompareMain.run(scenListFile, forgeSub, actualTraces, rulesFile);
            int code = CompareMain.exitCode(verdicts);

            Verdict chosen = null;
            for (Verdict v : verdicts) {
                if (v.scenario().equals(spec.scenario()) && v.outcome() == Verdict.Outcome.FAIL) {
                    chosen = v;
                    break;
                }
            }
            if (chosen == null) {
                for (Verdict v : verdicts) {
                    if (v.outcome() != Verdict.Outcome.PASS) {
                        chosen = v;
                        break;
                    }
                }
            }
            if (chosen == null) {
                chosen = Verdict.pass(spec.scenario());
            }

            boolean caught = (code == 1)
                    && chosen.outcome() == Verdict.Outcome.FAIL
                    && REAL_DIFF_CAUSES.contains(chosen.cause());
            boolean ok = spec.expectedCatchable() ? caught : !caught;
            String firstLine = chosen.detail().isEmpty() ? "" : chosen.detail().split("\n", 2)[0];
            return new MutationOutcome(spec.id(), spec.scenario(), spec.category(),
                    spec.expectedCatchable(), chosen.outcome().name(), chosen.cause().name(), firstLine, ok);
        } catch (Exception e) {
            return new MutationOutcome(spec.id(), spec.scenario(), spec.category(),
                    spec.expectedCatchable(), "ERROR", "MUTATOR_EXCEPTION", e.toString(), false);
        }
    }

    private static int clampParallel(int requested) {
        int maxAllowed = ForgeEnvSetup.isCi() ? 4 : 3;
        return Math.max(1, Math.min(requested, maxAllowed));
    }

    public record RandomCheckReport(boolean passed, int total, int caught, int valueMut, int deleteLine, int swapLines) {
    }

    public RandomCheckReport runRandomTraceCheck(int count, long seed) throws Exception {
        if (baselineDirOverride == null || !allTracesExist(baselineDir(), readScenarioList())) {
            runBaseline(false);
        }
        return runRandomTraceCheckFor(readScenarioList(), baselineDir(), rulesFile, count, seed);
    }

    private RandomCheckReport runRandomTraceCheckFor(
            List<String> scenarios, Path baseDir, Path rulesPath, int count, long seed) throws Exception {
        List<Rule> rules = Rule.load(rulesPath);
        List<Trace> realTraces = new ArrayList<>();
        List<Path> tracePaths = new ArrayList<>();
        for (String s : scenarios) {
            Path p = baseDir.resolve(s + ".jsonl");
            realTraces.add(TraceReader.read(p));
            tracePaths.add(p);
        }

        Random rng = new Random(seed);
        int caught = 0;
        int valCount = 0;
        int delCount = 0;
        int swapCount = 0;

        for (int trial = 0; trial < count; trial++) {
            int tIdx = rng.nextInt(realTraces.size());
            Trace forge = realTraces.get(tIdx);
            Path rawFile = tracePaths.get(tIdx);
            int op = trial % 3;
            boolean trialCaught;

            if (op == 0) {
                valCount++;
                Trace mutated = mutateOneRealValue(forge, rules, rng);
                Verdict v = new TraceComparator(rules).compare(forge, mutated);
                trialCaught = (v.outcome() == Verdict.Outcome.FAIL);
                if (!trialCaught) {
                    System.err.println("[RandomCheck] Trial " + trial + " (VALUE) MISSED on " + forge.scenario());
                }
            } else if (op == 1) {
                delCount++;
                if ((trial / 3) % 2 == 0) {
                    List<String> lines = new ArrayList<>(Files.readAllLines(rawFile, StandardCharsets.UTF_8));
                    int rm = 1 + rng.nextInt(lines.size() - 2);
                    lines.remove(rm);
                    boolean threw = false;
                    try {
                        TraceReader.parse(lines);
                    } catch (TraceFormatException expected) {
                        threw = true;
                    }
                    trialCaught = threw;
                } else {
                    List<Trace.Entry> entries = new ArrayList<>(forge.entries());
                    entries.remove(rng.nextInt(entries.size()));
                    Trace mutated = reindex(forge, entries);
                    Verdict v = new TraceComparator(rules).compare(forge, mutated);
                    trialCaught = (v.outcome() == Verdict.Outcome.FAIL);
                }
                if (!trialCaught) {
                    System.err.println("[RandomCheck] Trial " + trial + " (DELETE) MISSED on " + forge.scenario());
                }
            } else {
                swapCount++;
                List<Trace.Entry> entries = new ArrayList<>(forge.entries());
                List<int[]> swappable = new ArrayList<>();
                for (int i = 0; i < entries.size(); i++) {
                    for (int j = i + 1; j < entries.size(); j++) {
                        Trace.Entry a = entries.get(i);
                        Trace.Entry b = entries.get(j);
                        if (a.channel().equals(b.channel()) && !entriesEqualNormalized(a, b, forge, rules)) {
                            swappable.add(new int[]{i, j});
                        }
                    }
                }
                if (swappable.isEmpty()) {
                    throw new IllegalStateException("No swappable distinct entries in " + forge.scenario());
                }
                int[] pair = swappable.get(rng.nextInt(swappable.size()));
                Collections.swap(entries, pair[0], pair[1]);
                Trace mutated = reindex(forge, entries);
                Verdict v = new TraceComparator(rules).compare(forge, mutated);
                trialCaught = (v.outcome() == Verdict.Outcome.FAIL);
                if (!trialCaught) {
                    System.err.println("[RandomCheck] Trial " + trial + " (SWAP) MISSED on " + forge.scenario());
                }
            }
            if (trialCaught) {
                caught++;
            }
        }
        System.out.printf(Locale.ROOT, "[RandomCheck] Result: %d/%d caught (value=%d, delete=%d, swap=%d)%n",
                caught, count, valCount, delCount, swapCount);
        return new RandomCheckReport(caught == count, count, caught, valCount, delCount, swapCount);
    }

    private static boolean entriesEqualNormalized(Trace.Entry a, Trace.Entry b, Trace parent, List<Rule> rules) {
        Trace ta = new Trace(parent.scenario(), parent.seed(), "a",
                List.of(new Trace.Entry(0, a.channel(), a.tick(), a.kind(), a.name(), a.data())),
                Trace.Status.COMPLETED, null);
        Trace tb = new Trace(parent.scenario(), parent.seed(), "b",
                List.of(new Trace.Entry(0, b.channel(), b.tick(), b.kind(), b.name(), b.data())),
                Trace.Status.COMPLETED, null);
        return new TraceComparator(rules).compare(ta, tb).outcome() == Verdict.Outcome.PASS;
    }

    private static Trace mutateOneRealValue(Trace forge, List<Rule> rules, Random rng) {
        List<LeafTarget> targets = new ArrayList<>();
        for (int ei = 0; ei < forge.entries().size(); ei++) {
            Trace.Entry e = forge.entries().get(ei);
            collectLeaves(ei, e, e.data(), new ArrayList<>(), rules, targets);
        }
        if (targets.isEmpty()) {
            throw new IllegalStateException("No mutable leaves in trace " + forge.scenario());
        }
        LeafTarget chosen = targets.get(rng.nextInt(targets.size()));
        List<Trace.Entry> copy = new ArrayList<>(forge.entries());
        Trace.Entry old = copy.get(chosen.entryIndex);
        JsonObject newData = old.data().deepCopy();
        mutateAtPath(newData, chosen.path, chosen.isAlias);
        copy.set(chosen.entryIndex, new Trace.Entry(old.index(), old.channel(), old.tick(), old.kind(), old.name(), newData));
        return new Trace(forge.scenario(), forge.seed(), "mutated", copy, forge.status(), forge.error());
    }

    private record LeafTarget(int entryIndex, List<String> path, boolean isAlias) {
    }

    private static void collectLeaves(int entryIndex, Trace.Entry entry, JsonElement elem,
                                      List<String> path, List<Rule> rules, List<LeafTarget> out) {
        if (!path.isEmpty()) {
            for (Rule r : rules) {
                if (r.matches(entry, path)) {
                    if (r.mode() == Rule.Mode.IGNORE) {
                        return;
                    }
                    out.add(new LeafTarget(entryIndex, List.copyOf(path), true));
                    return;
                }
            }
        }
        if (elem.isJsonObject()) {
            for (Map.Entry<String, JsonElement> kv : elem.getAsJsonObject().entrySet()) {
                path.add(kv.getKey());
                collectLeaves(entryIndex, entry, kv.getValue(), path, rules, out);
                path.remove(path.size() - 1);
            }
        } else if (elem.isJsonArray()) {
            JsonArray arr = elem.getAsJsonArray();
            for (int i = 0; i < arr.size(); i++) {
                path.add(Integer.toString(i));
                collectLeaves(entryIndex, entry, arr.get(i), path, rules, out);
                path.remove(path.size() - 1);
            }
        } else if (!path.isEmpty()) {
            out.add(new LeafTarget(entryIndex, List.copyOf(path), false));
        }
    }

    private static void mutateAtPath(JsonElement root, List<String> path, boolean isAlias) {
        JsonElement cur = root;
        for (int i = 0; i < path.size() - 1; i++) {
            String step = path.get(i);
            cur = cur.isJsonArray() ? cur.getAsJsonArray().get(Integer.parseInt(step))
                    : cur.getAsJsonObject().get(step);
        }
        String last = path.get(path.size() - 1);
        JsonElement oldVal = cur.isJsonArray() ? cur.getAsJsonArray().get(Integer.parseInt(last))
                : cur.getAsJsonObject().get(last);
        JsonElement newVal;
        if (isAlias) {
            newVal = oldVal.isJsonPrimitive() && oldVal.getAsJsonPrimitive().isString()
                    ? new JsonPrimitive(999999)
                    : new JsonPrimitive("mutated_alias_type");
        } else if (oldVal.isJsonNull()) {
            newVal = new JsonPrimitive("non_null");
        } else if (oldVal.isJsonPrimitive()) {
            JsonPrimitive p = oldVal.getAsJsonPrimitive();
            if (p.isBoolean()) {
                newVal = new JsonPrimitive(!p.getAsBoolean());
            } else if (p.isNumber()) {
                newVal = new JsonPrimitive(p.getAsLong() + 1L);
            } else {
                newVal = new JsonPrimitive(p.getAsString() + "_mut");
            }
        } else {
            newVal = new JsonPrimitive("mutated");
        }
        if (cur.isJsonArray()) {
            cur.getAsJsonArray().set(Integer.parseInt(last), newVal);
        } else {
            cur.getAsJsonObject().add(last, newVal);
        }
    }

    private static Trace reindex(Trace orig, List<Trace.Entry> entries) {
        List<Trace.Entry> out = new ArrayList<>(entries.size());
        for (int i = 0; i < entries.size(); i++) {
            Trace.Entry e = entries.get(i);
            out.add(new Trace.Entry(i, e.channel(), e.tick(), e.kind(), e.name(), e.data()));
        }
        return new Trace(orig.scenario(), orig.seed(), "mutated", out, orig.status(), orig.error());
    }

    public boolean runVerifyAll(int determinismRuns, int parallel) throws Exception {
        runSetup();
        DeterminismReport det = runDeterminism(determinismRuns, parallel);
        CatalogReport patchRep = runMutationCatalog("patch-reverts", verifierDir.resolve("mutations.json"), parallel, 0);
        CatalogReport advRep = runMutationCatalog("adversarial", verifierDir.resolve("adversarial-mutations.json"), parallel, 0);
        RandomCheckReport randRep = runRandomTraceCheck(100, DEFAULT_SEED);

        JsonObject summary = new JsonObject();
        summary.addProperty("determinismPassed", det.passed);
        summary.addProperty("determinismRuns", det.runs);
        summary.addProperty("determinismZeroDiff", det.zeroDiffRuns);
        summary.addProperty("meanBoot1Ms", det.meanBoot1Ms);
        summary.addProperty("meanBoot2Ms", det.meanBoot2Ms);
        summary.add("meanScenarioMs", new Gson().toJsonTree(det.meanScenarioMs));
        summary.add("maxScenarioMs", new Gson().toJsonTree(det.maxScenarioMs));
        summary.addProperty("patchRevertsPassed", patchRep.passed);
        summary.addProperty("patchRevertsCaught", patchRep.caughtCount);
        summary.addProperty("patchRevertsExpected", patchRep.expectedCatchableCount);
        summary.addProperty("patchRevertsUnobservable", patchRep.unobservableCount);
        summary.addProperty("patchRevertsMislabeled", patchRep.mislabeledCount);
        summary.addProperty("adversarialPassed", advRep.passed);
        summary.addProperty("adversarialCaught", advRep.caughtCount);
        summary.addProperty("adversarialExpected", advRep.expectedCatchableCount);
        summary.addProperty("adversarialMislabeled", advRep.mislabeledCount);
        summary.addProperty("randomCheckPassed", randRep.passed);
        summary.addProperty("randomCheckCaught", randRep.caught);
        summary.addProperty("randomCheckTotal", randRep.total);

        Path outFile = env().cacheDir().resolve("verify-all-summary.json");
        Files.writeString(outFile, PRETTY_GSON.toJson(summary), StandardCharsets.UTF_8);
        System.out.println("[VerifyAll] Summary written to " + outFile);
        return det.passed && patchRep.passed && advRep.passed && randRep.passed;
    }

    public boolean runTimingBreakdown(Path catalogFile, String idsCsv, Path outPath) throws Exception {
        runBaseline(false);
        ForgeMutator mutator = new ForgeMutator(env());
        List<ForgeMutator.MutationSpec> allSpecs = ForgeMutator.loadCatalog(catalogFile);
        List<String> wanted = java.util.Arrays.stream(idsCsv.split(","))
                .map(String::strip).filter(s -> !s.isEmpty()).toList();
        List<ForgeMutator.MutationSpec> selected = new ArrayList<>();
        for (String id : wanted) {
            allSpecs.stream().filter(s -> s.id().equals(id)).findFirst()
                    .ifPresentOrElse(selected::add, () -> {
                        throw new IllegalArgumentException("Unknown mutation id: " + id);
                    });
        }
        List<String> allScenarios = readScenarioList();
        List<String> singleBootScenarios = allScenarios.stream().filter(s -> !SAVE_RELOAD.equals(s)).toList();

        JsonArray items = new JsonArray();
        System.out.println("=== RESTART-MODE TIMING BREAKDOWN (ms) ===");
        System.out.printf(Locale.ROOT, "%-32s %8s %8s %8s %8s %8s %8s %8s %8s%n",
                "mutation", "edit+jvc", "repack", "prepDir", "boot", "scens", "shutdn", "compare", "total");
        for (ForgeMutator.MutationSpec spec : selected) {
            long tAll0 = System.nanoTime();
            Path mutBase = env().cacheDir().resolve("timing-probe").resolve(spec.id());
            ForgeServerRunner.deleteTree(mutBase);
            ForgeMutator.TimedMutatedBuild built = mutator.buildTimed(spec, mutBase.resolve("build"));

            boolean needsReload = SAVE_RELOAD.equals(spec.scenario()) || "all".equalsIgnoreCase(spec.scenario());
            List<String> targetScenarios = needsReload ? allScenarios : singleBootScenarios;

            Path workDir = mutBase.resolve("run");
            Path actualTraces = mutBase.resolve("traces");
            ForgeServerRunner.RunResult runRes = runner().run(workDir, actualTraces, DEFAULT_SEED, "mutated-forge",
                    targetScenarios, built.build().mutatedServerJar(), built.build().mutatedUniversalJar());

            long tCmp0 = System.nanoTime();
            Path cmpDir = mutBase.resolve("cmp");
            Path forgeSub = cmpDir.resolve("forge");
            Files.createDirectories(forgeSub);
            Path scenListFile = cmpDir.resolve("scenarios.txt");
            Files.writeString(scenListFile, String.join("\n", targetScenarios) + "\n", StandardCharsets.UTF_8);
            for (String s : targetScenarios) {
                Files.copy(baselineDir().resolve(s + ".jsonl"), forgeSub.resolve(s + ".jsonl"),
                        StandardCopyOption.REPLACE_EXISTING);
            }
            List<Verdict> verdicts = CompareMain.run(scenListFile, forgeSub, actualTraces, rulesFile);
            double compareMs = (System.nanoTime() - tCmp0) / 1_000_000.0;
            double totalMs = (System.nanoTime() - tAll0) / 1_000_000.0;

            ForgeServerRunner.PhaseTimings pt = runRes.phaseTimings();
            double compileMs = built.timings().extractEditMs() + built.timings().javacMs();
            double repackMs = built.timings().repackageJarMs();
            double bootMs = pt.boot1StartupMs() + pt.boot2StartupMs();
            double scenMs = pt.boot1ScenariosMs() + pt.boot2ScenariosMs();
            double shutMs = pt.boot1ShutdownMs() + pt.boot2ShutdownMs();

            System.out.printf(Locale.ROOT, "%-32s %8.1f %8.1f %8.1f %8.1f %8.1f %8.1f %8.1f %8.1f%n",
                    spec.id(), compileMs, repackMs, pt.prepareDirMs(), bootMs, scenMs, shutMs, compareMs, totalMs);

            JsonObject row = new JsonObject();
            row.addProperty("id", spec.id());
            row.addProperty("scenario", spec.scenario());
            row.addProperty("twoBoot", needsReload);
            row.addProperty("extractEditMs", built.timings().extractEditMs());
            row.addProperty("javacMs", built.timings().javacMs());
            row.addProperty("repackageJarMs", repackMs);
            row.addProperty("prepareDirMs", pt.prepareDirMs());
            row.addProperty("bootStartupMs", bootMs);
            row.addProperty("scenariosMs", scenMs);
            row.addProperty("shutdownMs", shutMs);
            row.addProperty("compareMs", compareMs);
            row.addProperty("totalMs", totalMs);
            row.addProperty("exitCode", CompareMain.exitCode(verdicts));
            items.add(row);
        }
        JsonObject root = new JsonObject();
        root.add("items", items);
        if (outPath != null) {
            writeJson(outPath, root);
        }
        return true;
    }

    public boolean runFastProbe(Path outPath) throws Exception {
        env().ensureForgeServerInstalled();
        env().ensureModsBuilt();
        Path workDir = env().cacheDir().resolve("probe-fast").resolve("run");
        Path probeOut = env().cacheDir().resolve("probe-fast").resolve("out");
        ForgeServerRunner.deleteTree(probeOut);
        Files.createDirectories(probeOut);
        Path logFile = workDir.resolve("probe.log");
        List<String> extraArgs = List.of(
                "-Drotcennoc.verifier.probe.forgeJar=" + env().forgeServerJar().toAbsolutePath()
        );
        int rc = runner().runWithAgent(workDir, probeOut, DEFAULT_SEED, "probe", "probe", "all", logFile, extraArgs);
        Path reportFile = probeOut.resolve("probe-report.json");
        if (rc != 0 || !Files.exists(reportFile)) {
            System.err.println("[ProbeFast] Failed: exit=" + rc + ", log=" + logFile);
            if (Files.exists(logFile)) {
                String logText = Files.readString(logFile, StandardCharsets.UTF_8);
                System.err.println(logText.substring(Math.max(0, logText.length() - 4000)));
            }
            return false;
        }
        String text = Files.readString(reportFile, StandardCharsets.UTF_8);
        System.out.println("=== FAST VERIFIER AGENT PROBE REPORT ===");
        System.out.println(text);
        if (outPath != null) {
            Path abs = outPath.toAbsolutePath().normalize();
            if (abs.getParent() != null) {
                Files.createDirectories(abs.getParent());
            }
            Files.writeString(abs, text, StandardCharsets.UTF_8);
        }
        return true;
    }

    public boolean runAnalyzeHunks(Path outPath) throws Exception {
        env().ensureForgeServerInstalled();
        env().ensureModsBuilt();
        HunkAnalyzer.Summary summary = HunkAnalyzer.analyzeAll(env());
        String json = PRETTY_GSON.toJson(summary);
        System.out.println("=== FORGE 47.4.32 HUNK CLASSIFICATION (1,938 HUNKS) ===");
        System.out.println(json);
        if (outPath != null) {
            writeJson(outPath, summary);
        }
        return summary.totalHunks() == 1938;
    }

    public boolean runAnalyzeHunksBytecode(int threads, Path outPath) throws Exception {
        env().ensureForgeServerInstalled();
        env().ensureModsBuilt();
        HunkAnalyzer.BytecodeSummary summary = HunkAnalyzer.analyzeBytecodeAll(env(), threads);
        String json = PRETTY_GSON.toJson(summary);
        System.out.println("=== FORGE 47.4.32 BYTECODE-VERIFIED HUNK CLASSIFICATION (1,938 HUNKS) ===");
        System.out.println(json);
        if (outPath != null) {
            writeJson(outPath, summary);
        }
        return summary.totalHunks() == 1938;
    }

    public boolean runDaemonCommand(String action, int idleSec) throws Exception {
        Path stateFile = DaemonClient.defaultStateFile(env());
        return switch (action.toLowerCase(Locale.ROOT)) {
            case "start" -> {
                runBaseline(false);
                FastVerifierEngine engine = new FastVerifierEngine(env(), runner(), scenariosFile, rulesFile, baselineDir());
                DaemonClient dc = engine.ensureDaemonReady(new FastVerifierEngine.CheckOptions(
                        FastVerifierEngine.RunMode.AUTO, true, true, true, idleSec, false, false));
                System.out.println("[Daemon] Running on 127.0.0.1:" + dc.state().port() + " (pid=" + dc.state().pid() + ")");
                yield true;
            }
            case "status" -> {
                DaemonClient dc = DaemonClient.tryConnect(env(), stateFile);
                if (dc == null) {
                    System.out.println("[Daemon] Not running.");
                    yield false;
                }
                JsonObject pong = dc.ping();
                System.out.println("[Daemon] Running on 127.0.0.1:" + dc.state().port()
                        + " pid=" + dc.state().pid() + " status=" + pong);
                yield true;
            }
            case "stop" -> {
                boolean stopped = DaemonClient.stop(stateFile);
                System.out.println(stopped ? "[Daemon] Stopped." : "[Daemon] Was not running.");
                yield true;
            }
            default -> throw new IllegalArgumentException("Unknown daemon action: " + action + " (expected start|status|stop)");
        };
    }

    public boolean runCheckCommand(CliArgs cli, Path outPath) throws Exception {
        runBaseline(false);
        FastVerifierEngine.RunMode mode = FastVerifierEngine.RunMode.valueOf(
                cli.opt("mode", "auto").toUpperCase(Locale.ROOT));
        int idleSec = cli.optInt("idle-timeout", 600);
        boolean useCoverage = !cli.hasFlag("no-coverage");
        boolean verifyRevert = !cli.hasFlag("no-revert-check");
        FastVerifierEngine.CheckOptions opts = new FastVerifierEngine.CheckOptions(
                mode, useCoverage, verifyRevert, true, idleSec, false, false);

        FastVerifierEngine engine = new FastVerifierEngine(env(), runner(), scenariosFile, rulesFile, baselineDir());
        FastVerifierEngine.FastCheckResult res;

        String classOpt = cli.opt("class", null);
        String classFileOpt = cli.opt("class-file", null);
        String specOpt = cli.opt("spec", null);
        String idOpt = cli.opt("id", cli.pos(0, null));

        if (classOpt != null && classFileOpt != null) {
            String targetJar = cli.opt("target-jar", "server");
            res = engine.checkExternalClass(classOpt.replace('.', '/'), Path.of(classFileOpt), targetJar, opts);
        } else {
            ForgeMutator.MutationSpec spec;
            if (specOpt != null) {
                spec = new Gson().fromJson(Files.readString(Path.of(specOpt), StandardCharsets.UTF_8),
                        ForgeMutator.MutationSpec.class);
            } else if (idOpt != null && !idOpt.isBlank()) {
                spec = findMutationById(idOpt, cli.opt("catalog", null));
            } else {
                throw new IllegalArgumentException("check requires --id <id>, --spec <file>, or --class <name> --class-file <path>");
            }
            res = engine.checkSpec(spec, opts);
        }

        System.out.println("=== FAST CHECK RESULT ===");
        System.out.printf(Locale.ROOT, "  Target:     %s (%s)%n", res.id(), res.scenario());
        System.out.printf(Locale.ROOT, "  Mode:       %s%s%n", res.executionMode(),
                res.fallbackReason().isEmpty() ? "" : " (" + res.fallbackReason() + ")");
        System.out.printf(Locale.ROOT, "  Changed:    %s%n", res.changedMethods());
        System.out.printf(Locale.ROOT, "  Scenarios:  %s%n", res.scenariosRun());
        System.out.printf(Locale.ROOT, "  Verdict:    %s [%s] (revertSelfCheck=%s)%n",
                res.outcome(), res.cause(), res.revertSelfCheckPassed());
        System.out.printf(Locale.ROOT, "  Timings:    compile=%.0fms daemon/run=%.0fms compare=%.0fms total=%.0fms%n",
                res.compileMs(), res.daemonMs(), res.compareMs(), res.totalMs());
        if (!res.fullDetail().isEmpty()) {
            System.out.println("  First diff:");
            for (String line : res.fullDetail().split("\n")) {
                System.out.println("    " + line);
            }
        }
        if (outPath != null) {
            writeJson(outPath, res);
        }
        return "PASS".equals(res.outcome());
    }

    private ForgeMutator.MutationSpec findMutationById(String id, String explicitCatalog) throws IOException {
        List<Path> catalogs = explicitCatalog != null
                ? List.of(Path.of(explicitCatalog))
                : List.of(verifierDir.resolve("mutations.json"), verifierDir.resolve("adversarial-mutations.json"));
        for (Path cat : catalogs) {
            if (!Files.exists(cat)) {
                continue;
            }
            for (ForgeMutator.MutationSpec s : ForgeMutator.loadCatalog(cat)) {
                if (s.id().equals(id)) {
                    return s;
                }
            }
        }
        throw new IllegalArgumentException("Mutation id not found: " + id);
    }

    public record FastCatalogReport(
            boolean passed,
            String name,
            String mode,
            int total,
            int fastCount,
            int restartCount,
            int noCoverageCount,
            int expectedCatchableCount,
            int caughtCount,
            int unobservableCount,
            int mislabeledCount,
            double coverageProfileMs,
            long wallMs,
            double meanMsPerItem,
            double meanFastMsPerItem,
            List<FastVerifierEngine.FastCheckResult> details,
            List<MutationOutcome> outcomes
    ) {
    }

    public boolean runAutoRevertPlan(CliArgs cli, Path outPath) throws Exception {
        boolean includeClient = cli.hasFlag("include-client");
        if (includeClient) {
            runClientSetup();
        } else {
            runSetup();
        }
        Path splitFile = Path.of(cli.opt("split-file", verifierDir.resolve("split").resolve("questions.json").toString()));
        List<AutoRevertGenerator.TargetRequest> requests;
        String specFileOpt = cli.opt("spec-file", null);
        String questionsOpt = cli.opt("questions", null);
        String changeIdsOpt = cli.opt("change-ids", null);
        if (specFileOpt != null && !specFileOpt.isBlank()) {
            requests = AutoRevertGenerator.loadRequestsFile(Path.of(specFileOpt));
        } else if (questionsOpt != null && !questionsOpt.isBlank()) {
            List<String> qids = java.util.Arrays.stream(questionsOpt.split(","))
                    .map(String::strip).filter(s -> !s.isEmpty()).toList();
            requests = AutoRevertGenerator.requestsForQuestions(splitFile, qids);
        } else if (changeIdsOpt != null && !changeIdsOpt.isBlank()) {
            Map<String, AutoRevertGenerator.SplitChangeInfo> idx = AutoRevertGenerator.indexSplitManifest(splitFile);
            requests = new ArrayList<>();
            for (String cid : changeIdsOpt.split(",")) {
                String clean = cid.strip();
                if (clean.isEmpty()) continue;
                AutoRevertGenerator.SplitChangeInfo info = idx.get(clean);
                String qid = info != null ? info.splitQuestionId() : "";
                requests.add(new AutoRevertGenerator.TargetRequest(clean, qid, qid));
            }
        } else if (cli.hasFlag("all")) {
            requests = AutoRevertGenerator.requestsForAll(splitFile);
        } else {
            throw new IllegalArgumentException("auto-revert-plan requires --questions, --change-ids, --spec-file, or --all");
        }

        int threads = cli.optInt("threads", 0);
        AutoRevertGenerator.PlanReport report = AutoRevertGenerator.generate(env(), splitFile, requests, includeClient, threads);
        AutoRevertGenerator.Summary s = report.summary();
        System.out.printf(Locale.ROOT,
                "[AutoRevertPlan] total=%d (patch_edit=%d, non_patch=%d) compiled=%d ready=%d noDiff=%d compileErr=%d revErr=%d cleanErr=%d cliSkip=%d | server=%d/%d(%d ready) client=%d/%d(%d ready) elapsed=%dms%n",
                s.totalRequested(), s.patchEdits(), s.nonPatchEdits(), s.compiledTotal(), s.readyTotal(),
                s.noBytecodeDiffTotal(), s.compileErrorTotal(), s.reverseErrorTotal(), s.cleanCompileErrorTotal(),
                s.clientSkippedTotal(),
                s.serverCompiled(), s.serverTotal(), s.serverReady(),
                s.clientCompiled(), s.clientTotal(), s.clientReady(),
                s.elapsedMs());
        System.out.println("  byStatus: " + s.byStatus());
        System.out.println("  compileErrorCategories: " + s.compileErrorCategories());
        if (outPath != null) {
            writeJson(outPath, report);
        }
        String catOut = cli.opt("catalog-out", null);
        if (catOut != null && !catOut.isBlank()) {
            writeJson(Path.of(catOut), report.readySpecs());
        }
        String controlsOut = cli.opt("controls-out", null);
        String controlsFor = cli.opt("controls-for", null);
        if (controlsOut != null && !controlsOut.isBlank() && controlsFor != null && !controlsFor.isBlank()) {
            List<String> controlQids = java.util.Arrays.stream(controlsFor.split(","))
                    .map(String::strip).filter(x -> !x.isEmpty()).toList();
            AutoRevertGenerator.ControlReport controlReport =
                    AutoRevertGenerator.generateControls(env(), splitFile, controlQids);
            int readyCtl = 0;
            for (AutoRevertGenerator.ControlItem it : controlReport.items()) {
                if ("READY".equals(it.status())) readyCtl++;
            }
            System.out.printf(Locale.ROOT,
                    "[AutoRevertPlan] controls: %d/%d READY elapsed=%dms%n",
                    readyCtl, controlReport.items().size(), controlReport.elapsedMs());
            for (AutoRevertGenerator.ControlItem it : controlReport.items()) {
                if (!"READY".equals(it.status())) {
                    System.out.println("  [CONTROL-ERROR] " + it.questionId() + " " + it.targetMethod() + ": " + it.error());
                }
            }
            writeJson(Path.of(controlsOut), controlReport);
        }
        return s.reverseErrorTotal() == 0 && s.cleanCompileErrorTotal() == 0;
    }

    public boolean runFastCatalog(
            String label, Path catalogFile, FastVerifierEngine.RunMode mode,
            ShardMerger.ShardSpec shard, int limit, Long shuffleSeed,
            boolean useCoverage, boolean perSpecScenario, boolean stripDebug,
            boolean deleteCatalogAfterRead, Path outPath
    ) throws Exception {
        List<ForgeMutator.MutationSpec> allSpecs = ForgeMutator.loadCatalog(catalogFile);
        if (deleteCatalogAfterRead) {
            // The catalog names the spec and its category; it must not be readable by the game processes
            // that start later in this run (it lives in the writable cache shadow while they run).
            Files.deleteIfExists(catalogFile);
        }
        List<ForgeMutator.MutationSpec> specs = shard != null ? shard.select(allSpecs) : new ArrayList<>(allSpecs);
        if (limit > 0 && limit < specs.size()) {
            specs = new ArrayList<>(specs.subList(0, limit));
        }
        if (perSpecScenario && baselineDirOverride != null) {
            runSetup();
            Set<String> needed = new java.util.LinkedHashSet<>();
            for (ForgeMutator.MutationSpec s : specs) {
                if (s.scenario() != null && !s.scenario().isBlank() && !"all".equalsIgnoreCase(s.scenario())) {
                    needed.add(s.scenario());
                }
            }
            if (!needed.isEmpty() && !allTracesExist(baselineDir(), new ArrayList<>(needed))) {
                throw new IllegalStateException("Missing baseline trace(s) in " + baselineDir() + " for scenarios " + needed);
            }
        } else {
            runBaseline(false);
        }
        if (shuffleSeed != null) {
            Collections.shuffle(specs, new Random(shuffleSeed));
        }
        FastVerifierEngine engine = new FastVerifierEngine(env(), runner(), scenariosFile, rulesFile, baselineDir());
        FastVerifierEngine.CheckOptions opts = new FastVerifierEngine.CheckOptions(
                mode, useCoverage, true, false, 600, false, false, perSpecScenario, stripDebug);

        List<FastVerifierEngine.FastCheckResult> details = new ArrayList<>();
        List<MutationOutcome> outcomes = new ArrayList<>();
        long t0 = System.nanoTime();
        try {
            if (mode != FastVerifierEngine.RunMode.RESTART) {
                engine.ensureDaemonReady(opts);
            }
            for (ForgeMutator.MutationSpec spec : specs) {
                FastVerifierEngine.FastCheckResult r = engine.checkSpec(spec, opts);
                details.add(r);
                outcomes.add(r.toMutationOutcome());
                System.out.printf(Locale.ROOT,
                        "[Fast:%s] %-36s %-13s %-7s [%-13s] ok=%-5s %.0fms (scens=%d)%n",
                        label, r.id(), r.executionMode(), r.outcome(), r.cause(), r.ok(),
                        r.totalMs(), r.scenariosRun().size());
            }
        } finally {
            engine.closeScopedDaemon();
        }
        long wallMs = (System.nanoTime() - t0) / 1_000_000L;

        int fastCnt = 0;
        int restartCnt = 0;
        int noCovCnt = 0;
        int catchable = 0;
        int caught = 0;
        int unobs = 0;
        int mislabeled = 0;
        double fastMsSum = 0.0;
        boolean allOk = true;
        for (FastVerifierEngine.FastCheckResult r : details) {
            switch (r.executionMode()) {
                case "FAST_REDEFINE" -> {
                    fastCnt++;
                    fastMsSum += r.totalMs();
                }
                case "RESTART" -> restartCnt++;
                case "NO_COVERAGE" -> noCovCnt++;
                default -> { }
            }
            if ("ERROR".equals(r.outcome()) || "NO_COVERAGE".equals(r.outcome())) {
                allOk = false;
            }
            if (r.expectedCatchable()) {
                catchable++;
                if (r.ok()) caught++;
                else allOk = false;
            } else {
                unobs++;
                if (!r.ok()) {
                    mislabeled++;
                    allOk = false;
                }
            }
        }
        double meanAll = specs.isEmpty() ? 0.0 : (double) wallMs / specs.size();
        double meanFast = fastCnt == 0 ? 0.0 : fastMsSum / fastCnt;
        FastCatalogReport rep = new FastCatalogReport(
                allOk, label, mode.name(), specs.size(), fastCnt, restartCnt, noCovCnt,
                catchable, caught, unobs, mislabeled, engine.coverageProfileMs(),
                wallMs, meanAll, meanFast, details, outcomes);
        System.out.printf(Locale.ROOT,
                "[Fast:%s] Summary: %d/%d caught, %d unobs (%d mislabeled), fast=%d restart=%d noCov=%d, wall=%.1fs (mean=%.0fms, fastMean=%.0fms) passed=%s%n",
                label, caught, catchable, unobs, mislabeled, fastCnt, restartCnt, noCovCnt,
                wallMs / 1000.0, meanAll, meanFast, allOk);
        if (outPath != null) {
            writeJson(outPath, rep);
        }
        return allOk;
    }

    public boolean runCompareModes(Path restartFile, Path fastFile, Path outPath) throws IOException {
        List<MutationOutcome> restartList = loadOutcomesFromReport(restartFile);
        List<MutationOutcome> fastList = loadOutcomesFromReport(fastFile);
        FastVerifierEngine.ParityReport rep = FastVerifierEngine.compareRestartVsFast(restartList, fastList);
        System.out.printf(Locale.ROOT,
                "[CompareModes] %d/%d exact parity matches (mismatches=%d) passed=%s%n",
                rep.exactMatches(), rep.totalCompared(), rep.mismatches(), rep.passed());
        for (FastVerifierEngine.ParityDiff d : rep.diffs()) {
            System.out.printf(Locale.ROOT, "  [DIFF] %s.%s: restart='%s' vs fast='%s'%n",
                    d.id(), d.field(), d.restartValue(), d.fastValue());
        }
        if (outPath != null) {
            writeJson(outPath, rep);
        }
        return rep.passed();
    }

    public boolean runShuffleVerify(Path revertsRestartFile, Path advRestartFile,
                                    int rounds, long seed, Path outPath) throws Exception {
        runBaseline(false);
        List<ForgeMutator.MutationSpec> allSpecs = new ArrayList<>();
        allSpecs.addAll(ForgeMutator.loadCatalog(verifierDir.resolve("mutations.json")));
        allSpecs.addAll(ForgeMutator.loadCatalog(verifierDir.resolve("adversarial-mutations.json")));

        List<MutationOutcome> restartBaseline = new ArrayList<>();
        restartBaseline.addAll(loadOutcomesFromReport(revertsRestartFile));
        restartBaseline.addAll(loadOutcomesFromReport(advRestartFile));

        FastVerifierEngine engine = new FastVerifierEngine(env(), runner(), scenariosFile, rulesFile, baselineDir());
        FastVerifierEngine.ShuffleReport rep = engine.runShuffleVerification(allSpecs, restartBaseline, rounds, seed);
        if (outPath != null) {
            writeJson(outPath, rep);
        }
        return rep.passed();
    }

    public boolean runSwapStress(int swaps, Path outPath) throws Exception {
        runBaseline(false);
        List<ForgeMutator.MutationSpec> reverts = ForgeMutator.loadCatalog(verifierDir.resolve("mutations.json"));
        // Pick one representative hot-swappable mutation per scenario across all 10 packages
        List<String> poolIds = List.of(
                "P01a_s01_onLivingHurt_call",
                "P03_s02_onBlockBreakEvent",
                "P11_s03_ctor3_capNBT",
                "P23_s04_onExplosionDetonate",
                "P27_s05_commandEvent_full",
                "P31_s06_onAnvilChange",
                "P33_s07_onCustomPayload",
                "P35_s08_getShareTag",
                "P39_s09_load_ForgeData",
                "P41_s10_isAreaLoaded_guard"
        );
        List<ForgeMutator.MutationSpec> pool = new ArrayList<>();
        for (String id : poolIds) {
            reverts.stream().filter(s -> s.id().equals(id)).findFirst().ifPresent(pool::add);
        }
        FastVerifierEngine engine = new FastVerifierEngine(env(), runner(), scenariosFile, rulesFile, baselineDir());
        FastVerifierEngine.SwapStressReport rep = engine.runSwapStress(pool, swaps);
        System.out.printf(Locale.ROOT,
                "[SwapStress] %d/%d zero-diff reverts, %d/%d caught, wall=%.1fs (%.0fms/swap), heapDrift=%.2fMB, metaDrift=%.2fMB, passed=%s%n",
                rep.zeroDiffPostRevertChecks(), rep.totalSwaps(), rep.caughtMutatedChecks(), rep.totalSwaps(),
                rep.wallMs() / 1000.0, rep.meanMsPerSwap(), rep.heapDriftMb(), rep.metaspaceDriftMb(), rep.passed());
        if (!rep.failure().isEmpty()) {
            System.out.println("  [FAIL] " + rep.failure());
        }
        if (outPath != null) {
            writeJson(outPath, rep);
        }
        return rep.passed();
    }

    public boolean runRevertFaultTest(Path outPath) throws Exception {
        runBaseline(false);
        List<ForgeMutator.MutationSpec> reverts = ForgeMutator.loadCatalog(verifierDir.resolve("mutations.json"));
        List<String> ids = List.of(
                "P01a_s01_onLivingHurt_call",
                "P03_s02_onBlockBreakEvent",
                "P31_s06_onAnvilChange",
                "P42_s10_onCropsGrowPre"
        );
        List<ForgeMutator.MutationSpec> four = new ArrayList<>();
        for (String id : ids) {
            reverts.stream().filter(s -> s.id().equals(id)).findFirst().ifPresent(four::add);
        }
        // Real Forge hunk in an untested class to verify Requirement 4 (NO_COVERAGE -> not pass)
        ForgeMutator.MutationSpec uncovered = new ForgeMutator.MutationSpec(
                "U01_smelt_item_function_uncovered",
                "none",
                "uncovered_probe",
                "server",
                "net/minecraft/world/level/storage/loot/functions/SmeltItemFunction",
                "Revert hunk #1 in SmeltItemFunction (untested by current scenarios)",
                true,
                null,
                List.of(new ForgeMutator.Edit("revertPatchHunk", null, null, 1))
        );
        FastVerifierEngine engine = new FastVerifierEngine(env(), runner(), scenariosFile, rulesFile, baselineDir());
        FastVerifierEngine.FaultAndCoverageReport rep = engine.runRevertFaultAndCoverageTests(four, uncovered);
        if (outPath != null) {
            writeJson(outPath, rep);
        }
        return rep.passed();
    }

    public boolean runClientDaemonCommand(String action, int idleSec) throws Exception {
        Path stateFile = DaemonClient.defaultClientStateFile(env());
        return switch (action.toLowerCase(Locale.ROOT)) {
            case "start" -> {
                runClientBaseline(false);
                FastVerifierEngine engine = FastVerifierEngine.forClient(
                        env(), clientRunner(), clientScenariosFile, clientRulesFile, clientBaselineDir());
                DaemonClient dc = engine.ensureDaemonReady(new FastVerifierEngine.CheckOptions(
                        FastVerifierEngine.RunMode.AUTO, true, true, true, idleSec, false, false));
                System.out.println("[ClientDaemon] Running on 127.0.0.1:" + dc.state().port() + " (pid=" + dc.state().pid() + ")");
                yield true;
            }
            case "status" -> {
                DaemonClient dc = DaemonClient.tryConnect(env(), stateFile);
                if (dc == null) {
                    System.out.println("[ClientDaemon] Not running.");
                    yield false;
                }
                JsonObject pong = dc.ping();
                System.out.println("[ClientDaemon] Running on 127.0.0.1:" + dc.state().port()
                        + " pid=" + dc.state().pid() + " status=" + pong);
                yield true;
            }
            case "stop" -> {
                boolean stopped = DaemonClient.stop(stateFile);
                System.out.println(stopped ? "[ClientDaemon] Stopped." : "[ClientDaemon] Was not running.");
                yield true;
            }
            default -> throw new IllegalArgumentException("Unknown client-daemon action: " + action);
        };
    }

    public boolean runClientCheckCommand(CliArgs cli, Path outPath) throws Exception {
        runClientBaseline(false);
        FastVerifierEngine.RunMode mode = FastVerifierEngine.RunMode.valueOf(
                cli.opt("mode", "auto").toUpperCase(Locale.ROOT));
        int idleSec = cli.optInt("idle-timeout", 600);
        boolean useCoverage = !cli.hasFlag("no-coverage");
        boolean verifyRevert = !cli.hasFlag("no-revert-check");
        FastVerifierEngine.CheckOptions opts = new FastVerifierEngine.CheckOptions(
                mode, useCoverage, verifyRevert, true, idleSec, false, false);

        FastVerifierEngine engine = FastVerifierEngine.forClient(
                env(), clientRunner(), clientScenariosFile, clientRulesFile, clientBaselineDir());
        FastVerifierEngine.FastCheckResult res;

        String classOpt = cli.opt("class", null);
        String classFileOpt = cli.opt("class-file", null);
        String specOpt = cli.opt("spec", null);
        String idOpt = cli.opt("id", cli.pos(0, null));

        if (classOpt != null && classFileOpt != null) {
            String targetJar = cli.opt("target-jar", "client");
            res = engine.checkExternalClass(classOpt.replace('.', '/'), Path.of(classFileOpt), targetJar, opts);
        } else {
            ForgeMutator.MutationSpec spec;
            if (specOpt != null) {
                spec = new Gson().fromJson(Files.readString(Path.of(specOpt), StandardCharsets.UTF_8),
                        ForgeMutator.MutationSpec.class);
            } else if (idOpt != null && !idOpt.isBlank()) {
                spec = findClientMutationById(idOpt, cli.opt("catalog", null));
            } else {
                throw new IllegalArgumentException("client-check requires --id <id>, --spec <file>, or --class <name> --class-file <path>");
            }
            res = engine.checkSpec(spec, opts);
        }

        System.out.println("=== CLIENT FAST CHECK RESULT ===");
        System.out.printf(Locale.ROOT, "  Target:     %s (%s)%n", res.id(), res.scenario());
        System.out.printf(Locale.ROOT, "  Mode:       %s%s%n", res.executionMode(),
                res.fallbackReason().isEmpty() ? "" : " (" + res.fallbackReason() + ")");
        System.out.printf(Locale.ROOT, "  Changed:    %s%n", res.changedMethods());
        System.out.printf(Locale.ROOT, "  Scenarios:  %s%n", res.scenariosRun());
        System.out.printf(Locale.ROOT, "  Verdict:    %s [%s] (revertSelfCheck=%s)%n",
                res.outcome(), res.cause(), res.revertSelfCheckPassed());
        System.out.printf(Locale.ROOT, "  Timings:    compile=%.0fms daemon/run=%.0fms compare=%.0fms total=%.0fms%n",
                res.compileMs(), res.daemonMs(), res.compareMs(), res.totalMs());
        if (outPath != null) {
            writeJson(outPath, res);
        }
        return "PASS".equals(res.outcome());
    }

    private ForgeMutator.MutationSpec findClientMutationById(String id, String explicitCatalog) throws IOException {
        List<Path> catalogs = explicitCatalog != null
                ? List.of(Path.of(explicitCatalog))
                : List.of(verifierDir.resolve("client-mutations.json"), verifierDir.resolve("client-adversarial-mutations.json"));
        for (Path cat : catalogs) {
            if (!Files.exists(cat)) {
                continue;
            }
            for (ForgeMutator.MutationSpec s : ForgeMutator.loadCatalog(cat)) {
                if (s.id().equals(id)) {
                    return s;
                }
            }
        }
        throw new IllegalArgumentException("Client mutation id not found: " + id);
    }

    public boolean runClientFastCatalog(
            String label, Path catalogFile, FastVerifierEngine.RunMode mode,
            ShardMerger.ShardSpec shard, int limit, Long shuffleSeed,
            boolean useCoverage, Path outPath
    ) throws Exception {
        runClientBaseline(false);
        List<ForgeMutator.MutationSpec> allSpecs = ForgeMutator.loadCatalog(catalogFile);
        List<ForgeMutator.MutationSpec> specs = shard != null ? shard.select(allSpecs) : new ArrayList<>(allSpecs);
        if (limit > 0 && limit < specs.size()) {
            specs = new ArrayList<>(specs.subList(0, limit));
        }
        if (shuffleSeed != null) {
            Collections.shuffle(specs, new Random(shuffleSeed));
        }
        FastVerifierEngine engine = FastVerifierEngine.forClient(
                env(), clientRunner(), clientScenariosFile, clientRulesFile, clientBaselineDir());
        FastVerifierEngine.CheckOptions opts = new FastVerifierEngine.CheckOptions(
                mode, useCoverage, true, false, 600, false, false);

        List<FastVerifierEngine.FastCheckResult> details = new ArrayList<>();
        List<MutationOutcome> outcomes = new ArrayList<>();
        long t0 = System.nanoTime();
        try {
            if (mode != FastVerifierEngine.RunMode.RESTART) {
                engine.ensureDaemonReady(opts);
            }
            for (ForgeMutator.MutationSpec spec : specs) {
                FastVerifierEngine.FastCheckResult r = engine.checkSpec(spec, opts);
                details.add(r);
                outcomes.add(r.toMutationOutcome());
                System.out.printf(Locale.ROOT,
                        "[ClientFast:%s] %-38s %-13s %-7s [%-13s] ok=%-5s %.0fms (scens=%d)%n",
                        label, r.id(), r.executionMode(), r.outcome(), r.cause(), r.ok(),
                        r.totalMs(), r.scenariosRun().size());
            }
        } finally {
            engine.closeScopedDaemon();
        }
        long wallMs = (System.nanoTime() - t0) / 1_000_000L;

        int fastCnt = 0;
        int restartCnt = 0;
        int noCovCnt = 0;
        int catchable = 0;
        int caught = 0;
        int unobs = 0;
        int mislabeled = 0;
        double fastMsSum = 0.0;
        boolean allOk = true;
        for (FastVerifierEngine.FastCheckResult r : details) {
            switch (r.executionMode()) {
                case "FAST_REDEFINE" -> {
                    fastCnt++;
                    fastMsSum += r.totalMs();
                }
                case "RESTART" -> restartCnt++;
                case "NO_COVERAGE" -> noCovCnt++;
                default -> { }
            }
            if ("ERROR".equals(r.outcome()) || "NO_COVERAGE".equals(r.outcome())) {
                allOk = false;
            }
            if (r.expectedCatchable()) {
                catchable++;
                if (r.ok()) caught++;
                else allOk = false;
            } else {
                unobs++;
                if (!r.ok()) {
                    mislabeled++;
                    allOk = false;
                }
            }
        }
        double meanAll = specs.isEmpty() ? 0.0 : (double) wallMs / specs.size();
        double meanFast = fastCnt == 0 ? 0.0 : fastMsSum / fastCnt;
        FastCatalogReport rep = new FastCatalogReport(
                allOk, label, mode.name(), specs.size(), fastCnt, restartCnt, noCovCnt,
                catchable, caught, unobs, mislabeled, engine.coverageProfileMs(),
                wallMs, meanAll, meanFast, details, outcomes);
        System.out.printf(Locale.ROOT,
                "[ClientFast:%s] Summary: %d/%d caught, %d unobs (%d mislabeled), fast=%d restart=%d noCov=%d, wall=%.1fs (mean=%.0fms, fastMean=%.0fms) passed=%s%n",
                label, caught, catchable, unobs, mislabeled, fastCnt, restartCnt, noCovCnt,
                wallMs / 1000.0, meanAll, meanFast, allOk);
        if (outPath != null) {
            writeJson(outPath, rep);
        }
        return allOk;
    }

    public boolean runClientRevertFaultTest(Path outPath) throws Exception {
        runClientBaseline(false);
        List<ForgeMutator.MutationSpec> reverts = ForgeMutator.loadCatalog(verifierDir.resolve("client-mutations.json"));
        List<String> ids = List.of(
                "CP01_c01_onScreenKeyReleasedPre",
                "CP25_c06_bg_top_line_hardcoded",
                "CP33_c08_onBlockColorsInit",
                "CP45_c11_handleCameraTransforms"
        );
        List<ForgeMutator.MutationSpec> four = new ArrayList<>();
        for (String id : ids) {
            reverts.stream().filter(s -> s.id().equals(id)).findFirst().ifPresent(four::add);
        }
        // Real Forge client hunk in an untested class to verify NO_COVERAGE -> not pass
        ForgeMutator.MutationSpec uncovered = new ForgeMutator.MutationSpec(
                "CU01_chat_screen_uncovered",
                "none",
                "uncovered_probe",
                "client",
                "net/minecraft/client/gui/screens/ChatScreen",
                "Revert hunk #1 in ChatScreen (untested by current client scenarios)",
                true,
                null,
                List.of(new ForgeMutator.Edit("revertPatchHunk", null, null, 1))
        );
        FastVerifierEngine engine = FastVerifierEngine.forClient(
                env(), clientRunner(), clientScenariosFile, clientRulesFile, clientBaselineDir());
        FastVerifierEngine.FaultAndCoverageReport rep = engine.runRevertFaultAndCoverageTests(four, uncovered);
        if (outPath != null) {
            writeJson(outPath, rep);
        }
        return rep.passed();
    }

    private static List<MutationOutcome> loadOutcomesFromReport(Path file) throws IOException {
        JsonObject root = com.google.gson.JsonParser.parseString(
                Files.readString(file, StandardCharsets.UTF_8)).getAsJsonObject();
        JsonArray arr = root.getAsJsonArray("outcomes");
        if (arr == null) {
            throw new IllegalArgumentException("Report missing 'outcomes' array: " + file);
        }
        Gson gson = new Gson();
        List<MutationOutcome> out = new ArrayList<>(arr.size());
        for (JsonElement e : arr) {
            out.add(gson.fromJson(e, MutationOutcome.class));
        }
        return out;
    }

    private List<String> readScenarioList() throws IOException {
        return Files.readAllLines(scenariosFile, StandardCharsets.UTF_8).stream()
                .map(String::strip)
                .filter(s -> !s.isEmpty() && !s.startsWith("#"))
                .toList();
    }

    private static boolean allTracesExist(Path dir, List<String> scenarios) {
        for (String s : scenarios) {
            if (!Files.exists(dir.resolve(s + ".jsonl"))) {
                return false;
            }
        }
        return true;
    }
}
