package io.github.lijiahua1024.rotcennoc.verifier;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.mutator.ForgeMutator;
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
import java.util.regex.Pattern;

/**
 * Fast verification engine backed by a resident Forge daemon with automatic restart fallback,
 * coverage-based scenario selection, and three-layer swap-back integrity verification.
 *
 * Uses the untouched {@link CompareMain}, {@link TraceComparator}, and {@code verifier/rules.json}.
 */
public final class FastVerifierEngine {
    private static final long DEFAULT_SEED = 20261226L;
    private static final String SAVE_RELOAD = "s09_block_entity_save_reload";
    private static final Set<String> SLOW_CLIENT_SCENARIOS = Set.of(
            "c09_model_bakery_bake",
            "c14_client_network"
    );
    private static final Pattern NO_TRACE_PATH_RE = Pattern.compile("No trace at .*[/\\\\]([^/\\\\]+\\.jsonl)");
    private static final Set<Verdict.Cause> REAL_DIFF_CAUSES = EnumSet.of(
            Verdict.Cause.VALUE,
            Verdict.Cause.MISSING_ENTRY,
            Verdict.Cause.EXTRA_ENTRY,
            Verdict.Cause.SWAPPED,
            Verdict.Cause.CRASHED
    );

    public static final class RevertVerificationException extends RuntimeException {
        public RevertVerificationException(String message) {
            super(message);
        }
    }

    public enum RunMode {
        AUTO, FAST, RESTART
    }

    public record CheckOptions(
            RunMode mode,
            boolean selectByCoverage,
            boolean verifyRevertSelfCheck,
            boolean persistentDaemon,
            int idleTimeoutSec,
            boolean faultInjectSkipRevert,
            boolean faultInjectSkipBytecodeVerify,
            boolean perSpecScenario,
            boolean stripDebug
    ) {
        public CheckOptions(
                RunMode mode,
                boolean selectByCoverage,
                boolean verifyRevertSelfCheck,
                boolean persistentDaemon,
                int idleTimeoutSec,
                boolean faultInjectSkipRevert,
                boolean faultInjectSkipBytecodeVerify
        ) {
            this(mode, selectByCoverage, verifyRevertSelfCheck, persistentDaemon, idleTimeoutSec,
                    faultInjectSkipRevert, faultInjectSkipBytecodeVerify, false, false);
        }

        public CheckOptions(
                RunMode mode,
                boolean selectByCoverage,
                boolean verifyRevertSelfCheck,
                boolean persistentDaemon,
                int idleTimeoutSec,
                boolean faultInjectSkipRevert,
                boolean faultInjectSkipBytecodeVerify,
                boolean perSpecScenario
        ) {
            this(mode, selectByCoverage, verifyRevertSelfCheck, persistentDaemon, idleTimeoutSec,
                    faultInjectSkipRevert, faultInjectSkipBytecodeVerify, perSpecScenario, false);
        }

        public static CheckOptions defaults(boolean persistentDaemon) {
            return new CheckOptions(RunMode.AUTO, true, true, persistentDaemon, 600, false, false, false, false);
        }
    }

    public record FastCheckResult(
            String id,
            String scenario,
            String category,
            boolean expectedCatchable,
            String executionMode,       // FAST_REDEFINE, RESTART, NO_COVERAGE
            String fallbackReason,
            List<String> changedMethods,
            List<String> scenariosRun,
            String outcome,
            String cause,
            String firstDiff,
            String fullDetail,
            boolean ok,
            boolean revertSelfCheckPassed,
            double compileMs,
            double daemonMs,
            double compareMs,
            double totalMs
    ) {
        public VerifierSuiteMain.MutationOutcome toMutationOutcome() {
            return new VerifierSuiteMain.MutationOutcome(
                    id, scenario, category, expectedCatchable, outcome, cause, firstDiff, ok);
        }
    }

    private final ForgeEnvSetup env;
    private final ForgeServerRunner runner;
    private final ForgeClientRunner clientRunner;
    private final boolean clientSide;
    private final Path scenariosFile;
    private final Path rulesFile;
    private final Path baselineDir;
    private final ForgeMutator mutator;

    private DaemonClient activeDaemon;
    private boolean activeDaemonPersistent;
    private boolean coverageProfiled;
    private double coverageProfileMs;
    private int coverageInstrumentedClasses;

    public FastVerifierEngine(ForgeEnvSetup env, ForgeServerRunner runner,
                              Path scenariosFile, Path rulesFile, Path baselineDir) throws IOException {
        this.env = env;
        this.runner = runner;
        this.clientRunner = null;
        this.clientSide = false;
        this.scenariosFile = scenariosFile;
        this.rulesFile = rulesFile;
        this.baselineDir = baselineDir;
        this.mutator = new ForgeMutator(env);
    }

    private FastVerifierEngine(ForgeEnvSetup env, ForgeClientRunner clientRunner,
                               Path scenariosFile, Path rulesFile, Path baselineDir) throws IOException {
        this.env = env;
        this.runner = null;
        this.clientRunner = clientRunner;
        this.clientSide = true;
        this.scenariosFile = scenariosFile;
        this.rulesFile = rulesFile;
        this.baselineDir = baselineDir;
        this.mutator = ForgeMutator.forClient(env);
    }

    public static FastVerifierEngine forClient(ForgeEnvSetup env, ForgeClientRunner clientRunner,
                                               Path clientScenariosFile, Path clientRulesFile,
                                               Path clientBaselineDir) throws IOException {
        return new FastVerifierEngine(env, clientRunner, clientScenariosFile, clientRulesFile, clientBaselineDir);
    }

    public DaemonClient ensureDaemonReady(CheckOptions opts) throws IOException, InterruptedException {
        if (activeDaemon != null) {
            try {
                JsonObject pong = activeDaemon.ping();
                if (pong.has("ok") && pong.get("ok").getAsBoolean()
                        && (!pong.has("poisoned") || !pong.get("poisoned").getAsBoolean())) {
                    coverageProfiled = pong.has("coverageProfiled") && pong.get("coverageProfiled").getAsBoolean();
                    if (opts.selectByCoverage() && !coverageProfiled) {
                        runCoverageProfile(activeDaemon);
                    }
                    return activeDaemon;
                }
            } catch (Exception ignored) {
                activeDaemon = null;
            }
        }

        Path stateFile = opts.persistentDaemon()
                ? (clientSide ? DaemonClient.defaultClientStateFile(env) : DaemonClient.defaultStateFile(env))
                : null;
        String daemonDirName = clientSide ? "daemon-client" : "daemon";
        Path workDir = opts.persistentDaemon()
                ? env.cacheDir().resolve(daemonDirName).resolve("persistent-run")
                : env.cacheDir().resolve(daemonDirName).resolve("scoped-" + System.nanoTime());

        activeDaemonPersistent = opts.persistentDaemon();
        activeDaemon = clientSide
                ? DaemonClient.connectOrStartClient(
                        env, clientRunner, stateFile, workDir, DEFAULT_SEED, opts.idleTimeoutSec(), opts.persistentDaemon())
                : DaemonClient.connectOrStart(
                        env, runner, stateFile, workDir, DEFAULT_SEED, opts.idleTimeoutSec(), opts.persistentDaemon());

        JsonObject pong = activeDaemon.ping();
        coverageProfiled = pong.has("coverageProfiled") && pong.get("coverageProfiled").getAsBoolean();
        if (opts.selectByCoverage() && !coverageProfiled) {
            runCoverageProfile(activeDaemon);
        }
        return activeDaemon;
    }

    private void runCoverageProfile(DaemonClient daemon) throws IOException {
        Path scratch = env.cacheDir().resolve(clientSide ? "daemon-client" : "daemon").resolve("coverage-scratch");
        ForgeServerRunner.deleteTree(scratch);
        JsonObject resp = daemon.profileCoverage(DEFAULT_SEED, scratch);
        if (!resp.has("ok") || !resp.get("ok").getAsBoolean()) {
            throw new IllegalStateException("Coverage profiling failed: " + resp);
        }
        coverageProfiled = true;
        coverageProfileMs = resp.get("profileMs").getAsDouble();
        coverageInstrumentedClasses = resp.get("instrumentedClasses").getAsInt();
        System.out.printf(Locale.ROOT,
                "[FastVerifier:%s] Profiled coverage (%d classes instrumented, %d unique methods executed, %.1f ms)%n",
                clientSide ? "client" : "server",
                coverageInstrumentedClasses, resp.get("uniqueMethodsExecuted").getAsInt(), coverageProfileMs);
    }

    public void closeScopedDaemon() {
        if (activeDaemon != null && !activeDaemonPersistent) {
            activeDaemon.shutdownAndWait();
            activeDaemon = null;
            coverageProfiled = false;
        }
    }

    public void forceShutdownDaemon() {
        if (activeDaemon != null) {
            activeDaemon.shutdownAndWait();
            activeDaemon = null;
            coverageProfiled = false;
        }
    }

    public double coverageProfileMs() {
        return coverageProfileMs;
    }

    public FastCheckResult checkSpec(ForgeMutator.MutationSpec spec, CheckOptions opts)
            throws IOException, InterruptedException {
        long tAll0 = System.nanoTime();
        List<String> allScenarios = readScenarioList();

        if (opts.mode() == RunMode.RESTART) {
            return runRestartFallback(spec, allScenarios, "explicit restart mode", List.of(), opts, tAll0);
        }

        // Compile clean (cached) & mutated classes in memory (zero jar repackaging!)
        long tComp0 = System.nanoTime();
        Map<String, byte[]> cleanClasses = mutator.getOrCompileCleanClasses(spec.className(), spec.resolvedTargetJar());
        ForgeMutator.CompiledClasses mutCompiled = mutator.compileMutatedClasses(spec, null);
        if (opts.stripDebug()) {
            // Question reverts and controls run debug-stripped: no line numbers / source file names.
            mutCompiled = ForgeMutator.stripCompiledDebug(mutCompiled);
        }
        double compileMs = (System.nanoTime() - tComp0) / 1_000_000.0;

        return checkCompiledClasses(
                spec.id(), spec.scenario(), spec.category(), spec.expectedCatchable(),
                spec.className(), cleanClasses, mutCompiled.classes(),
                spec, allScenarios, opts, compileMs, tAll0);
    }

    /**
     * Checks a pre-compiled class file or directory directly against the resident Forge daemon
     * (used by Stage 4 problem-solving agents via {@code check --class ... --class-file ...}).
     */
    public FastCheckResult checkExternalClass(String internalClassName, Path classFileOrDir,
                                              String targetJar, CheckOptions opts)
            throws IOException, InterruptedException {
        long tAll0 = System.nanoTime();
        List<String> allScenarios = readScenarioList();
        long tComp0 = System.nanoTime();
        Map<String, byte[]> cleanClasses = mutator.getOrCompileCleanClasses(internalClassName, targetJar);
        Map<String, byte[]> mutatedClasses = new LinkedHashMap<>(cleanClasses);
        if (Files.isDirectory(classFileOrDir)) {
            try (var stream = Files.walk(classFileOrDir)) {
                for (Path p : stream.filter(f -> f.toString().endsWith(".class")).toList()) {
                    String rel = classFileOrDir.relativize(p).toString().replace('\\', '/');
                    if (rel.equals(internalClassName + ".class") || rel.startsWith(internalClassName + "$")) {
                        mutatedClasses.put(rel, Files.readAllBytes(p));
                    }
                }
            }
        } else {
            mutatedClasses.put(internalClassName + ".class", Files.readAllBytes(classFileOrDir));
        }
        double compileMs = (System.nanoTime() - tComp0) / 1_000_000.0;

        return checkCompiledClasses(
                "external:" + internalClassName, "all", "external", false,
                internalClassName, cleanClasses, mutatedClasses,
                null, allScenarios, opts, compileMs, tAll0);
    }

    private FastCheckResult checkCompiledClasses(
            String id, String scenario, String category, boolean expectedCatchable,
            String className, Map<String, byte[]> cleanClasses, Map<String, byte[]> mutatedClasses,
            ForgeMutator.MutationSpec specForFallback, List<String> allScenarios,
            CheckOptions opts, double compileMs, long tAll0
    ) throws IOException, InterruptedException {
        DaemonClient daemon = ensureDaemonReady(opts);

        Path reqDir = env.cacheDir().resolve(clientSide ? "fast-runs-client" : "fast-runs").resolve(sanitize(id));
        Path mutatedTraceDir = reqDir.resolve("mutated");
        Path revertTraceDir = reqDir.resolve("revert");
        ForgeServerRunner.deleteTree(reqDir);
        Files.createDirectories(mutatedTraceDir);
        Files.createDirectories(revertTraceDir);

        List<String> explicitScenarios = null;
        if (!opts.selectByCoverage()) {
            if (opts.perSpecScenario() && scenario != null && !scenario.isBlank() && !"all".equalsIgnoreCase(scenario)) {
                explicitScenarios = List.of(scenario);
            } else if (clientSide) {
                explicitScenarios = "all".equalsIgnoreCase(scenario)
                        ? allScenarios
                        : allScenarios.stream()
                                .filter(s -> !SLOW_CLIENT_SCENARIOS.contains(s) || s.equals(scenario))
                                .toList();
            } else {
                boolean needsReload = SAVE_RELOAD.equals(scenario) || "all".equalsIgnoreCase(scenario);
                explicitScenarios = needsReload
                        ? allScenarios
                        : allScenarios.stream().filter(s -> !SAVE_RELOAD.equals(s)).toList();
            }
        }

        long tDaemon0 = System.nanoTime();
        JsonObject resp = daemon.swapAndRun(
                id, className, cleanClasses, mutatedClasses,
                explicitScenarios, opts.selectByCoverage(),
                DEFAULT_SEED, clientSide ? "mutated-forge-client" : "mutated-forge",
                mutatedTraceDir, revertTraceDir,
                opts.verifyRevertSelfCheck(),
                opts.faultInjectSkipRevert(),
                opts.faultInjectSkipBytecodeVerify()
        );
        double daemonMs = (System.nanoTime() - tDaemon0) / 1_000_000.0;

        String status = resp.has("status") ? resp.get("status").getAsString() : "ERROR";
        if ("REVERT_FAILED".equals(status) || (resp.has("fatal") && resp.get("fatal").getAsBoolean())) {
            String err = resp.has("error") ? resp.get("error").getAsString() : resp.toString();
            forceShutdownDaemon();
            throw new RevertVerificationException("Daemon revert verification failed on " + id + ": " + err);
        }
        if (!resp.has("ok") || !resp.get("ok").getAsBoolean()) {
            String err = resp.has("error") ? resp.get("error").getAsString() : resp.toString();
            forceShutdownDaemon();
            throw new IllegalStateException("Daemon RPC error on " + id + ": " + err);
        }

        List<String> changedMethods = readStrings(resp.getAsJsonArray("changedMethods"));
        List<String> coveringScenarios = readStrings(resp.getAsJsonArray("coveringScenarios"));

        if ("NO_COVERAGE".equals(status)) {
            double totalMs = (System.nanoTime() - tAll0) / 1_000_000.0;
            String msg = "No test coverage: no scenario executed " + changedMethods;
            return new FastCheckResult(
                    id, scenario, category, expectedCatchable,
                    "NO_COVERAGE", "no scenario executed changed methods",
                    changedMethods, List.of(),
                    "NO_COVERAGE", "NO_COVERAGE", msg, msg,
                    false, true, compileMs, daemonMs, 0.0, totalMs);
        }

        if ("NEEDS_RESTART".equals(status)) {
            String reason = resp.has("reason") ? resp.get("reason").getAsString() : "ineligible for redefine";
            if (opts.mode() == RunMode.FAST || specForFallback == null) {
                double totalMs = (System.nanoTime() - tAll0) / 1_000_000.0;
                return new FastCheckResult(
                        id, scenario, category, expectedCatchable,
                        "NEEDS_RESTART", reason, changedMethods, coveringScenarios,
                        "ERROR", "NEEDS_RESTART", reason, reason,
                        false, true, compileMs, daemonMs, 0.0, totalMs);
            }
            System.out.println("[FastVerifier] Falling back to RESTART for " + id + ": " + reason);
            return runRestartFallback(specForFallback, allScenarios, reason, changedMethods, opts, tAll0);
        }

        // Layer 3: Verify post-revert self-comparison has 0 differences against clean baseline!
        boolean scenarioCrashed = resp.has("scenarioCrashed") && resp.get("scenarioCrashed").getAsBoolean();
        boolean scenarioThrewError = resp.has("scenarioThrewError") && resp.get("scenarioThrewError").getAsBoolean();
        long tCmp0 = System.nanoTime();
        boolean revertSelfCheckPassed = true;
        if (opts.verifyRevertSelfCheck() && !scenarioThrewError) {
            List<Verdict> revertVerdicts = compareSubset(reqDir.resolve("cmp-revert"), coveringScenarios, revertTraceDir);
            int revCode = CompareMain.exitCode(revertVerdicts);
            if (revCode != 0) {
                StringBuilder detail = new StringBuilder("Post-revert self-comparison failed on " + id + " (exit=" + revCode + "):");
                for (Verdict v : revertVerdicts) {
                    if (v.outcome() != Verdict.Outcome.PASS) {
                        detail.append(" ").append(v.scenario()).append("[").append(v.cause()).append("] ")
                                .append(firstLine(v.detail()));
                    }
                }
                forceShutdownDaemon();
                throw new RevertVerificationException(detail.toString());
            }
            if (clientSide) {
                ScreenshotComparator.DirectoryDiffReport shotRev =
                        ScreenshotComparator.compareTraceDirectories(coveringScenarios, baselineDir, revertTraceDir);
                if (!shotRev.allExact()) {
                    forceShutdownDaemon();
                    throw new RevertVerificationException("Post-revert screenshot mismatch on " + id
                            + ": exact=" + shotRev.exactMatches() + "/" + shotRev.totalScreenshots()
                            + " maxChDiff=" + shotRev.maxChannelDiff());
                }
            }
        }

        // If the mutated run crashed or threw a JVM Error (e.g. StackOverflowError in P20),
        // confirm in restart mode so boot-time crashes (NO_TRACE) vs in-scenario crashes (CRASHED)
        // match real Forge 100%, and recycle daemon if a JVM Error occurred.
        if ((scenarioCrashed || scenarioThrewError) && opts.mode() == RunMode.AUTO && specForFallback != null) {
            if (scenarioThrewError) {
                forceShutdownDaemon();
            }
            String reason = scenarioThrewError
                    ? "mutated scenario threw JVM Error (" + resp.get("crashDetail").getAsString() + ")"
                    : "mutated scenario crashed (" + resp.get("crashDetail").getAsString() + ")";
            return runRestartFallback(specForFallback, allScenarios, reason, changedMethods, opts, tAll0);
        }

        // Compare mutated traces against baseline using untouched CompareMain
        List<Verdict> verdicts = compareSubset(reqDir.resolve("cmp-mutated"), coveringScenarios, mutatedTraceDir);
        double compareMs = (System.nanoTime() - tCmp0) / 1_000_000.0;
        int code = CompareMain.exitCode(verdicts);
        Verdict chosen = pickChosenVerdict(verdicts, scenario);

        boolean caught = (code == 1)
                && chosen.outcome() == Verdict.Outcome.FAIL
                && REAL_DIFF_CAUSES.contains(chosen.cause());
        boolean ok = expectedCatchable ? caught : !caught;
        double totalMs = (System.nanoTime() - tAll0) / 1_000_000.0;

        return new FastCheckResult(
                id, scenario, category, expectedCatchable,
                "FAST_REDEFINE", "", changedMethods, coveringScenarios,
                chosen.outcome().name(), chosen.cause().name(),
                firstLine(chosen.detail()), chosen.detail(),
                ok, revertSelfCheckPassed,
                compileMs, daemonMs, compareMs, totalMs);
    }

    private FastCheckResult runRestartFallback(
            ForgeMutator.MutationSpec spec, List<String> allScenarios,
            String reason, List<String> changedMethods, CheckOptions opts, long tAll0
    ) throws IOException, InterruptedException {
        // Random per-run directory: the restart-mode game process sees this path as user.dir, so it must not
        // reveal which mutation (real revert or behavior-preserving control) is running or be guessable.
        byte[] nonce = new byte[8];
        new java.security.SecureRandom().nextBytes(nonce);
        Path mutBase = env.cacheDir().resolve(clientSide ? "fast-restart-fallback-client" : "fast-restart-fallback")
                .resolve("run-" + java.util.HexFormat.of().formatHex(nonce));
        ForgeServerRunner.deleteTree(mutBase);

        long tComp0 = System.nanoTime();
        ForgeMutator.TimedMutatedBuild built = mutator.buildTimed(spec, mutBase.resolve("build"), opts.stripDebug());
        double compileMs = built.timings().totalBuildMs();

        List<String> targetScenarios;
        if (opts.perSpecScenario() && spec.scenario() != null && !spec.scenario().isBlank()
                && !"all".equalsIgnoreCase(spec.scenario())) {
            targetScenarios = List.of(spec.scenario());
        } else if (clientSide) {
            targetScenarios = "all".equalsIgnoreCase(spec.scenario())
                    ? allScenarios
                    : allScenarios.stream()
                            .filter(s -> !SLOW_CLIENT_SCENARIOS.contains(s) || s.equals(spec.scenario()))
                            .toList();
        } else {
            boolean needsReload = SAVE_RELOAD.equals(spec.scenario()) || "all".equalsIgnoreCase(spec.scenario());
            targetScenarios = needsReload
                    ? allScenarios
                    : allScenarios.stream().filter(s -> !SAVE_RELOAD.equals(s)).toList();
        }

        long tRun0 = System.nanoTime();
        Path workDir = mutBase.resolve("run");
        Path actualTraces = mutBase.resolve("traces");
        if (clientSide) {
            clientRunner.run(workDir, actualTraces, DEFAULT_SEED, "mutated-forge-client", "main",
                    targetScenarios, built.build().mutatedServerJar(), built.build().mutatedUniversalJar(), null);
        } else {
            runner.run(workDir, actualTraces, DEFAULT_SEED, "mutated-forge",
                    targetScenarios, built.build().mutatedServerJar(), built.build().mutatedUniversalJar());
        }
        double runMs = (System.nanoTime() - tRun0) / 1_000_000.0;

        long tCmp0 = System.nanoTime();
        List<Verdict> verdicts = compareSubset(mutBase.resolve("cmp"), targetScenarios, actualTraces);
        double compareMs = (System.nanoTime() - tCmp0) / 1_000_000.0;
        int code = CompareMain.exitCode(verdicts);
        Verdict chosen = pickChosenVerdict(verdicts, spec.scenario());

        boolean caught = (code == 1)
                && chosen.outcome() == Verdict.Outcome.FAIL
                && REAL_DIFF_CAUSES.contains(chosen.cause());
        boolean ok = spec.expectedCatchable() ? caught : !caught;
        double totalMs = (System.nanoTime() - tAll0) / 1_000_000.0;

        return new FastCheckResult(
                spec.id(), spec.scenario(), spec.category(), spec.expectedCatchable(),
                "RESTART", reason, changedMethods, targetScenarios,
                chosen.outcome().name(), chosen.cause().name(),
                firstLine(chosen.detail()), chosen.detail(),
                ok, true, compileMs, runMs, compareMs, totalMs);
    }

    public List<Verdict> compareSubset(Path cmpDir, List<String> scenarios, Path actualTraces) throws IOException {
        ForgeServerRunner.deleteTree(cmpDir);
        Path forgeSub = cmpDir.resolve("forge");
        Files.createDirectories(forgeSub);
        Path scenListFile = cmpDir.resolve("scenarios.txt");
        Files.writeString(scenListFile, String.join("\n", scenarios) + "\n", StandardCharsets.UTF_8);
        for (String s : scenarios) {
            Files.copy(baselineDir.resolve(s + ".jsonl"), forgeSub.resolve(s + ".jsonl"),
                    StandardCopyOption.REPLACE_EXISTING);
        }
        return CompareMain.run(scenListFile, forgeSub, actualTraces, rulesFile);
    }

    public record ParityDiff(
            String id,
            String field,
            String restartValue,
            String fastValue
    ) {
    }

    public record ParityReport(
            boolean passed,
            int totalCompared,
            int exactMatches,
            int mismatches,
            List<ParityDiff> diffs
    ) {
    }

    /**
     * Strictly verifies 1:1 parity between restart-mode outcomes and fast-mode outcomes on
     * {@code outcome}, {@code cause}, normalized {@code firstDiff} (normalizing only temp path prefix
     * in {@code NO_TRACE} messages), and {@code ok}.
     */
    public static ParityReport compareRestartVsFast(
            List<VerifierSuiteMain.MutationOutcome> restartList,
            List<VerifierSuiteMain.MutationOutcome> fastList
    ) {
        Map<String, VerifierSuiteMain.MutationOutcome> restartMap = new LinkedHashMap<>();
        for (VerifierSuiteMain.MutationOutcome mo : restartList) {
            restartMap.put(mo.id(), mo);
        }
        Map<String, VerifierSuiteMain.MutationOutcome> fastMap = new LinkedHashMap<>();
        for (VerifierSuiteMain.MutationOutcome mo : fastList) {
            fastMap.put(mo.id(), mo);
        }

        List<ParityDiff> diffs = new ArrayList<>();
        int exact = 0;
        for (Map.Entry<String, VerifierSuiteMain.MutationOutcome> e : restartMap.entrySet()) {
            String id = e.getKey();
            VerifierSuiteMain.MutationOutcome r = e.getValue();
            VerifierSuiteMain.MutationOutcome f = fastMap.get(id);
            if (f == null) {
                diffs.add(new ParityDiff(id, "presence", "present", "missing"));
                continue;
            }
            boolean itemOk = true;
            if (!r.outcome().equals(f.outcome())) {
                diffs.add(new ParityDiff(id, "outcome", r.outcome(), f.outcome()));
                itemOk = false;
            }
            if (!r.cause().equals(f.cause())) {
                diffs.add(new ParityDiff(id, "cause", r.cause(), f.cause()));
                itemOk = false;
            }
            String rDiff = normalizeDiff(r.cause(), r.firstDiff());
            String fDiff = normalizeDiff(f.cause(), f.firstDiff());
            if (!rDiff.equals(fDiff)) {
                diffs.add(new ParityDiff(id, "firstDiff", rDiff, fDiff));
                itemOk = false;
            }
            if (r.ok() != f.ok()) {
                diffs.add(new ParityDiff(id, "ok", Boolean.toString(r.ok()), Boolean.toString(f.ok())));
                itemOk = false;
            }
            if (itemOk) {
                exact++;
            }
        }
        for (String id : fastMap.keySet()) {
            if (!restartMap.containsKey(id)) {
                diffs.add(new ParityDiff(id, "presence", "missing", "present"));
            }
        }
        return new ParityReport(diffs.isEmpty() && exact == restartMap.size(),
                restartMap.size(), exact, restartMap.size() - exact, diffs);
    }

    public static String normalizeDiff(String cause, String diff) {
        if (diff == null) {
            return "";
        }
        if ("NO_TRACE".equals(cause)) {
            return NO_TRACE_PATH_RE.matcher(diff).replaceFirst("No trace at <dir>/$1");
        }
        return diff;
    }

    public record ShuffleRoundSummary(
            int round,
            long seed,
            int total,
            int exactMatches,
            int fastCount,
            int restartCount,
            long wallMs,
            boolean passed,
            List<ParityDiff> diffs
    ) {
    }

    public record ShuffleReport(
            boolean passed,
            int rounds,
            int mutationsPerRound,
            List<ShuffleRoundSummary> roundSummaries
    ) {
    }

    /** Criterion 2: Run all mutations in shuffled orders across N rounds and verify identical results. */
    public ShuffleReport runShuffleVerification(
            List<ForgeMutator.MutationSpec> allSpecs,
            List<VerifierSuiteMain.MutationOutcome> restartBaseline,
            int rounds,
            long baseSeed
    ) throws IOException, InterruptedException {
        CheckOptions opts = CheckOptions.defaults(false);
        List<ShuffleRoundSummary> summaries = new ArrayList<>();
        boolean allPassed = true;
        try {
            ensureDaemonReady(opts);
            for (int r = 1; r <= rounds; r++) {
                long seed = baseSeed + r * 7919L;
                List<ForgeMutator.MutationSpec> shuffled = new ArrayList<>(allSpecs);
                Collections.shuffle(shuffled, new Random(seed));

                long t0 = System.nanoTime();
                List<VerifierSuiteMain.MutationOutcome> outcomes = new ArrayList<>();
                int fastCnt = 0;
                int restartCnt = 0;
                for (ForgeMutator.MutationSpec spec : shuffled) {
                    FastCheckResult res = checkSpec(spec, opts);
                    outcomes.add(res.toMutationOutcome());
                    if ("FAST_REDEFINE".equals(res.executionMode())) {
                        fastCnt++;
                    } else if ("RESTART".equals(res.executionMode())) {
                        restartCnt++;
                    }
                }
                long wallMs = (System.nanoTime() - t0) / 1_000_000L;
                ParityReport pr = compareRestartVsFast(restartBaseline, outcomes);
                summaries.add(new ShuffleRoundSummary(
                        r, seed, shuffled.size(), pr.exactMatches(), fastCnt, restartCnt, wallMs, pr.passed(), pr.diffs()));
                System.out.printf(Locale.ROOT,
                        "[ShuffleVerify] Round %d/%d (seed=%d): %d/%d exact match (fast=%d, restart=%d, wall=%.1fs) passed=%s%n",
                        r, rounds, seed, pr.exactMatches(), shuffled.size(), fastCnt, restartCnt, wallMs / 1000.0, pr.passed());
                if (!pr.passed()) {
                    allPassed = false;
                }
            }
        } finally {
            closeScopedDaemon();
        }
        return new ShuffleReport(allPassed, rounds, allSpecs.size(), summaries);
    }

    public record MemorySample(
            int swapIndex,
            double heapUsedMb,
            double heapCommittedMb,
            double metaspaceUsedMb,
            double metaspaceCommittedMb,
            long loadedClassCount
    ) {
    }

    public record SwapStressReport(
            boolean passed,
            int totalSwaps,
            int zeroDiffPostRevertChecks,
            int caughtMutatedChecks,
            long wallMs,
            double meanMsPerSwap,
            List<MemorySample> memorySamples,
            double heapDriftMb,
            double metaspaceDriftMb,
            String failure
    ) {
    }

    /**
     * Criterion 3: Run 200 consecutive hot-swap + swap-back cycles in a single daemon process,
     * executing a self-comparison after EVERY swap-back (must be 200/200 zero-diff) and sampling
     * post-GC heap + Metaspace every 20 swaps to detect memory leaks.
     */
    public SwapStressReport runSwapStress(List<ForgeMutator.MutationSpec> pool, int totalSwaps)
            throws IOException, InterruptedException {
        CheckOptions opts = CheckOptions.defaults(false);
        List<MemorySample> samples = new ArrayList<>();
        int zeroDiff = 0;
        int caughtMutated = 0;
        String failure = "";
        long t0 = System.nanoTime();
        try {
            DaemonClient daemon = ensureDaemonReady(opts);
            samples.add(sampleMemory(daemon, 0));

            for (int i = 1; i <= totalSwaps; i++) {
                ForgeMutator.MutationSpec spec = pool.get((i - 1) % pool.size());
                FastCheckResult res = checkSpec(spec, opts);
                if (!"FAST_REDEFINE".equals(res.executionMode())) {
                    failure = "Swap #" + i + " (" + spec.id() + ") fell back to " + res.executionMode()
                            + ": " + res.fallbackReason();
                    break;
                }
                if (!res.revertSelfCheckPassed()) {
                    failure = "Swap #" + i + " (" + spec.id() + ") post-revert self-check failed";
                    break;
                }
                zeroDiff++;
                if (res.ok()) {
                    caughtMutated++;
                } else {
                    failure = "Swap #" + i + " (" + spec.id() + ") unexpected verdict: "
                            + res.outcome() + " [" + res.cause() + "]";
                    break;
                }
                if (i % 20 == 0 || i == totalSwaps) {
                    MemorySample ms = sampleMemory(daemon, i);
                    samples.add(ms);
                    System.out.printf(Locale.ROOT,
                            "[SwapStress] %3d/%d swaps: zeroDiff=%d, heap=%.1fMB, metaspace=%.1fMB, classes=%d%n",
                            i, totalSwaps, zeroDiff, ms.heapUsedMb(), ms.metaspaceUsedMb(), ms.loadedClassCount());
                }
            }
        } catch (RevertVerificationException e) {
            failure = e.getMessage();
        } finally {
            closeScopedDaemon();
        }
        long wallMs = (System.nanoTime() - t0) / 1_000_000L;
        double meanMs = totalSwaps > 0 ? (double) wallMs / totalSwaps : 0.0;

        // Compare warm post-GC memory at swap 20 (after JIT warmup) vs final swap 200
        MemorySample baselineSample = samples.size() >= 2 ? samples.get(1) : (samples.isEmpty() ? null : samples.get(0));
        MemorySample finalSample = samples.isEmpty() ? null : samples.get(samples.size() - 1);
        double heapDrift = (baselineSample != null && finalSample != null)
                ? finalSample.heapUsedMb() - baselineSample.heapUsedMb() : 0.0;
        double metaDrift = (baselineSample != null && finalSample != null)
                ? finalSample.metaspaceUsedMb() - baselineSample.metaspaceUsedMb() : 0.0;

        // Fail if post-GC heap or metaspace grew continuously beyond generous noise bounds
        boolean memoryOk = heapDrift < 64.0 && metaDrift < 48.0;
        if (failure.isEmpty() && !memoryOk) {
            failure = String.format(Locale.ROOT,
                    "Memory drift exceeded threshold: heapDrift=%.2fMB, metaspaceDrift=%.2fMB",
                    heapDrift, metaDrift);
        }
        boolean passed = failure.isEmpty() && zeroDiff == totalSwaps && caughtMutated == totalSwaps;
        return new SwapStressReport(passed, totalSwaps, zeroDiff, caughtMutated, wallMs, meanMs,
                samples, heapDrift, metaDrift, failure);
    }

    private static MemorySample sampleMemory(DaemonClient daemon, int swapIndex) throws IOException {
        JsonObject resp = daemon.gcMemory();
        JsonObject m = resp.getAsJsonObject("memory");
        double mb = 1024.0 * 1024.0;
        return new MemorySample(
                swapIndex,
                m.get("heapUsedBytes").getAsLong() / mb,
                m.get("heapCommittedBytes").getAsLong() / mb,
                m.get("metaspaceUsedBytes").getAsLong() / mb,
                m.get("metaspaceCommittedBytes").getAsLong() / mb,
                m.get("loadedClassCount").getAsLong()
        );
    }

    public record FaultTestCase(
            String name,
            boolean passed,
            boolean stoppedImmediately,
            int processedBeforeStop,
            int skippedAfterStop,
            String detectedError
    ) {
    }

    public record FaultAndCoverageReport(
            boolean passed,
            FaultTestCase bytecodeReadbackFault,
            FaultTestCase selfCompareFault,
            boolean uncoveredReportedAsNoCoverage,
            String uncoveredDetail
    ) {
    }

    /**
     * Criterion 4 + Requirement 4 verification:
     *  1. Inject skip-revert fault -> Layer 2 JVMTI readback catches it on item #2 and halts (items #3,#4 NOT run).
     *  2. Inject skip-revert + skip-bytecode-verify fault -> Layer 3 post-revert self-comparison catches it on item #2 and halts.
     *  3. Check a real Forge hunk in an untested class -> immediately reports NO_COVERAGE and ok=false.
     */
    public FaultAndCoverageReport runRevertFaultAndCoverageTests(
            List<ForgeMutator.MutationSpec> fourSpecs,
            ForgeMutator.MutationSpec uncoveredSpec
    ) throws IOException, InterruptedException {
        FaultTestCase caseA = runSingleFaultBatch("layer2_jvmti_readback", fourSpecs, true, false);
        FaultTestCase caseB = runSingleFaultBatch("layer3_post_revert_self_compare", fourSpecs, true, true);

        boolean uncovOk = false;
        String uncovDetail = "";
        try {
            FastCheckResult uncov = checkSpec(uncoveredSpec, CheckOptions.defaults(false));
            uncovOk = "NO_COVERAGE".equals(uncov.executionMode())
                    && "NO_COVERAGE".equals(uncov.outcome())
                    && !uncov.ok();
            uncovDetail = uncov.executionMode() + " / " + uncov.outcome() + " / ok=" + uncov.ok()
                    + " / " + uncov.firstDiff();
            System.out.println("[UncoveredTest] " + uncoveredSpec.id() + " -> " + uncovDetail);
        } finally {
            closeScopedDaemon();
        }

        boolean passed = caseA.passed() && caseB.passed() && uncovOk;
        return new FaultAndCoverageReport(passed, caseA, caseB, uncovOk, uncovDetail);
    }

    private FaultTestCase runSingleFaultBatch(
            String name, List<ForgeMutator.MutationSpec> specs,
            boolean skipRevert, boolean skipBytecodeVerify
    ) throws IOException, InterruptedException {
        int processed = 0;
        String error = "";
        boolean stopped = false;
        try {
            ensureDaemonReady(CheckOptions.defaults(false));
            for (int i = 0; i < specs.size(); i++) {
                boolean injectHere = (i == 1); // Break swap-back on item #2 of 4
                CheckOptions opts = new CheckOptions(
                        RunMode.AUTO, true, true, false, 600,
                        injectHere && skipRevert,
                        injectHere && skipBytecodeVerify
                );
                try {
                    checkSpec(specs.get(i), opts);
                    processed++;
                } catch (RevertVerificationException e) {
                    stopped = true;
                    error = e.getMessage();
                    break;
                }
            }
        } finally {
            closeScopedDaemon();
        }
        int skipped = specs.size() - processed - (stopped ? 1 : 0);
        boolean passed = stopped && processed == 1 && skipped == specs.size() - 2;
        System.out.printf(Locale.ROOT,
                "[RevertFault:%s] stopped=%s processedBefore=%d skippedAfter=%d passed=%s err=%s%n",
                name, stopped, processed, skipped, passed, error);
        return new FaultTestCase(name, passed, stopped, processed, skipped, error);
    }

    private static Verdict pickChosenVerdict(List<Verdict> verdicts, String preferredScenario) {
        for (Verdict v : verdicts) {
            if (v.scenario().equals(preferredScenario) && v.outcome() == Verdict.Outcome.FAIL) {
                return v;
            }
        }
        for (Verdict v : verdicts) {
            if (v.outcome() != Verdict.Outcome.PASS) {
                return v;
            }
        }
        return Verdict.pass(preferredScenario);
    }

    private List<String> readScenarioList() throws IOException {
        return Files.readAllLines(scenariosFile, StandardCharsets.UTF_8).stream()
                .map(String::strip)
                .filter(s -> !s.isEmpty() && !s.startsWith("#"))
                .toList();
    }

    private static List<String> readStrings(JsonArray arr) {
        List<String> out = new ArrayList<>();
        if (arr != null) {
            for (JsonElement e : arr) {
                out.add(e.getAsString());
            }
        }
        return out;
    }

    private static String firstLine(String s) {
        return (s == null || s.isEmpty()) ? "" : s.split("\n", 2)[0];
    }

    private static String sanitize(String s) {
        String clean = s.replaceAll("[^a-zA-Z0-9._-]", "_");
        if (clean.length() <= 96) {
            return clean;
        }
        try {
            byte[] hash = java.security.MessageDigest.getInstance("SHA-256")
                    .digest(s.getBytes(StandardCharsets.UTF_8));
            String hex = java.util.HexFormat.of().formatHex(hash).substring(0, 12);
            return clean.substring(0, 80) + "_" + hex;
        } catch (Exception e) {
            return clean.substring(0, 96);
        }
    }
}
