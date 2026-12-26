package io.github.lijiahua1024.rotcennoc.verifier;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import io.github.lijiahua1024.rotcennoc.verifier.mutator.ForgeMutator;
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
 * Unified CLI for the Artynis Rotcennoc verifier suite (tasks/03-verifier.md).
 *
 * Commands:
 *   setup
 *   baseline
 *   determinism [runs=20] [parallel=3]
 *   patch-reverts [catalog=verifier/mutations.json] [parallel=3]
 *   adversarial [catalog=verifier/adversarial-mutations.json] [parallel=3]
 *   random-trace-check [count=100] [seed=20261226]
 *   verify-all [runs=20] [parallel=3]
 */
public final class VerifierSuiteMain {
    private static final long DEFAULT_SEED = 20261226L;
    private static final String SAVE_RELOAD = "s09_block_entity_save_reload";
    private static final Set<Verdict.Cause> REAL_DIFF_CAUSES = EnumSet.of(
            Verdict.Cause.VALUE,
            Verdict.Cause.MISSING_ENTRY,
            Verdict.Cause.EXTRA_ENTRY,
            Verdict.Cause.SWAPPED,
            Verdict.Cause.CRASHED
    );

    private final Path repoRoot;
    private final Path verifierDir;
    private final Path scenariosFile;
    private final Path rulesFile;
    private final ForgeEnvSetup env;
    private final ForgeServerRunner runner;

    public VerifierSuiteMain(Path repoRoot) {
        this.repoRoot = repoRoot.toAbsolutePath().normalize();
        this.verifierDir = this.repoRoot.resolve("verifier");
        this.scenariosFile = this.verifierDir.resolve("scenarios.txt");
        this.rulesFile = this.verifierDir.resolve("rules.json");
        this.env = new ForgeEnvSetup(this.repoRoot);
        this.runner = new ForgeServerRunner(this.env);
    }

    public static void main(String[] args) throws Exception {
        if (args.length < 1) {
            System.err.println("Usage: VerifierSuiteMain <setup|baseline|determinism|patch-reverts|adversarial|random-trace-check|verify-all> [args...]");
            System.exit(2);
        }
        Path root = Path.of(System.getProperty("rotcennoc.root", ".")).toAbsolutePath().normalize();
        if (!Files.exists(root.resolve("verifier").resolve("scenarios.txt"))) {
            // If invoked with cwd=verifier/, step up one directory.
            if (Files.exists(root.resolve("scenarios.txt"))) {
                root = root.getParent();
            }
        }
        VerifierSuiteMain suite = new VerifierSuiteMain(root);
        String cmd = args[0];
        boolean ok = switch (cmd) {
            case "setup" -> {
                suite.runSetup();
                yield true;
            }
            case "baseline" -> {
                suite.runBaseline(true);
                yield true;
            }
            case "determinism" -> {
                int runs = args.length > 1 ? Integer.parseInt(args[1]) : 20;
                int parallel = args.length > 2 ? Integer.parseInt(args[2]) : 3;
                yield suite.runDeterminism(runs, parallel).passed;
            }
            case "patch-reverts" -> {
                Path catalog = args.length > 1 ? Path.of(args[1]) : suite.verifierDir.resolve("mutations.json");
                int parallel = args.length > 2 ? Integer.parseInt(args[2]) : 3;
                yield suite.runMutationCatalog("patch-reverts", catalog, parallel).passed;
            }
            case "adversarial" -> {
                Path catalog = args.length > 1 ? Path.of(args[1]) : suite.verifierDir.resolve("adversarial-mutations.json");
                int parallel = args.length > 2 ? Integer.parseInt(args[2]) : 3;
                yield suite.runMutationCatalog("adversarial", catalog, parallel).passed;
            }
            case "random-trace-check" -> {
                int count = args.length > 1 ? Integer.parseInt(args[1]) : 100;
                long seed = args.length > 2 ? Long.parseLong(args[2]) : DEFAULT_SEED;
                yield suite.runRandomTraceCheck(count, seed).passed;
            }
            case "verify-all" -> {
                int runs = args.length > 1 ? Integer.parseInt(args[1]) : 20;
                int parallel = args.length > 2 ? Integer.parseInt(args[2]) : 3;
                yield suite.runVerifyAll(runs, parallel);
            }
            default -> {
                System.err.println("Unknown command: " + cmd);
                yield false;
            }
        };
        System.exit(ok ? 0 : 1);
    }

    public void runSetup() throws IOException, InterruptedException {
        env.ensureForgeServerInstalled();
        env.ensureModsBuilt();
        System.out.println("[Setup] Forge 47.4.32 server & verifier mods ready.");
    }

    public Path baselineDir() {
        return env.cacheDir().resolve("baseline-traces");
    }

    public ForgeServerRunner.RunResult runBaseline(boolean force) throws IOException, InterruptedException {
        env.ensureForgeServerInstalled();
        env.ensureModsBuilt();
        List<String> scenarios = readScenarioList();
        Path baseTraces = baselineDir();
        if (!force && allTracesExist(baseTraces, scenarios)) {
            System.out.println("[Baseline] Reusing existing baseline at " + baseTraces);
            return null;
        }
        Path workDir = env.cacheDir().resolve("runs").resolve("baseline");
        System.out.println("[Baseline] Running clean Forge 47.4.32 baseline (" + scenarios.size() + " scenarios)...");
        ForgeServerRunner.RunResult res = runner.run(workDir, baseTraces, DEFAULT_SEED, "forge-server",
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

    public DeterminismReport runDeterminism(int runs, int parallel) throws Exception {
        int threads = Math.max(1, Math.min(parallel, 3));
        runBaseline(true);
        List<String> scenarios = readScenarioList();
        Path baseTraces = baselineDir();

        System.out.printf(Locale.ROOT, "[Determinism] Running %d consecutive Forge runs (parallel=%d)...%n", runs, threads);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        List<Future<ForgeServerRunner.RunResult>> futures = new ArrayList<>();
        for (int i = 1; i <= runs; i++) {
            final int runIdx = i;
            futures.add(pool.submit(() -> {
                Path work = env.cacheDir().resolve("runs").resolve("det-" + runIdx);
                Path traces = env.cacheDir().resolve("traces-det").resolve("run-" + runIdx);
                return runner.run(work, traces, DEFAULT_SEED, "forge-server", scenarios, null, null);
            }));
        }

        int zeroDiff = 0;
        List<String> failures = new ArrayList<>();
        List<Long> boot1List = new ArrayList<>();
        List<Long> boot2List = new ArrayList<>();
        Map<String, List<Double>> scenarioTimings = new LinkedHashMap<>();
        for (String s : scenarios) {
            scenarioTimings.put(s, new ArrayList<>());
        }

        try {
            for (int i = 0; i < futures.size(); i++) {
                int runIdx = i + 1;
                ForgeServerRunner.RunResult res = futures.get(i).get();
                boot1List.add(res.boot1WallMs());
                boot2List.add(res.boot2WallMs());
                res.scenarioMs().forEach((k, v) -> scenarioTimings.computeIfAbsent(k, x -> new ArrayList<>()).add(v));

                List<Verdict> verdicts = CompareMain.run(scenariosFile, baseTraces, res.traceDir(), rulesFile);
                int code = CompareMain.exitCode(verdicts);
                if (code == 0) {
                    zeroDiff++;
                    System.out.printf(Locale.ROOT, "[Determinism] Run %02d/%02d: PASS (0 diffs, boot1=%dms, boot2=%dms)%n",
                            runIdx, runs, res.boot1WallMs(), res.boot2WallMs());
                } else {
                    StringBuilder sb = new StringBuilder("Run " + runIdx + " exit=" + code + ":");
                    for (Verdict v : verdicts) {
                        if (v.outcome() != Verdict.Outcome.PASS) {
                            sb.append(" ").append(v.scenario()).append("[").append(v.cause()).append("]=")
                                    .append(v.detail().replace('\n', ' '));
                        }
                    }
                    String msg = sb.toString();
                    failures.add(msg);
                    System.out.println("[Determinism] Run " + runIdx + ": FAIL - " + msg);
                }
            }
        } finally {
            pool.shutdownNow();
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
            List<MutationOutcome> outcomes
    ) {
    }

    public CatalogReport runMutationCatalog(String label, Path catalogFile, int parallel) throws Exception {
        int threads = Math.max(1, Math.min(parallel, 3));
        runBaseline(false);
        List<ForgeMutator.MutationSpec> specs = ForgeMutator.loadCatalog(catalogFile);
        ForgeMutator mutator = new ForgeMutator(env);
        List<String> allScenarios = readScenarioList();
        List<String> singleBootScenarios = allScenarios.stream().filter(s -> !SAVE_RELOAD.equals(s)).toList();

        System.out.printf(Locale.ROOT, "[%s] Running %d mutations from %s (parallel=%d)...%n",
                label, specs.size(), catalogFile.getFileName(), threads);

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

        int catchable = 0;
        int caught = 0;
        int unobs = 0;
        boolean allOk = true;
        for (MutationOutcome mo : outcomes) {
            if (mo.expectedCatchable()) {
                catchable++;
                if (mo.ok()) {
                    caught++;
                } else {
                    allOk = false;
                }
            } else {
                unobs++;
            }
        }
        System.out.printf(Locale.ROOT, "[%s] Summary: %d/%d catchable mutations caught (%d unobservable documented).%n",
                label, caught, catchable, unobs);
        return new CatalogReport(allOk, label, specs.size(), catchable, caught, unobs, outcomes);
    }

    private MutationOutcome executeSingleMutation(String label, ForgeMutator mutator, ForgeMutator.MutationSpec spec,
                                                  List<String> allScenarios, List<String> singleBootScenarios) {
        try {
            Path mutBase = env.cacheDir().resolve("mutations").resolve(label).resolve(spec.id());
            ForgeServerRunner.deleteTree(mutBase);
            ForgeMutator.MutatedBuild built = mutator.build(spec, mutBase.resolve("build"));

            boolean needsReload = SAVE_RELOAD.equals(spec.scenario()) || "all".equalsIgnoreCase(spec.scenario());
            List<String> targetScenarios = needsReload ? allScenarios : singleBootScenarios;

            Path workDir = mutBase.resolve("run");
            Path actualTraces = mutBase.resolve("traces");
            runner.run(workDir, actualTraces, DEFAULT_SEED, "mutated-forge",
                    targetScenarios, built.mutatedServerJar(), built.mutatedUniversalJar());

            // Prepare matching baseline subset directory and scenario list for CompareMain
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

            // Pick target scenario's verdict if it failed, else first failing verdict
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

    public record RandomCheckReport(boolean passed, int total, int caught, int valueMut, int deleteLine, int swapLines) {
    }

    /**
     * Criterion 4b: Randomly pick 100 locations across real recorded Forge traces,
     * either mutate one value, delete one line, or swap two lines, and verify 100/100 are caught.
     */
    public RandomCheckReport runRandomTraceCheck(int count, long seed) throws Exception {
        runBaseline(false);
        List<String> scenarios = readScenarioList();
        List<Rule> rules = Rule.load(rulesFile);
        List<Trace> realTraces = new ArrayList<>();
        List<Path> tracePaths = new ArrayList<>();
        for (String s : scenarios) {
            Path p = baselineDir().resolve(s + ".jsonl");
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
            int op = trial % 3; // balanced coverage of value-mutate, delete-line, swap-lines
            boolean trialCaught;

            if (op == 0) {
                valCount++;
                // Mutate one non-ignored leaf value in a random entry of a real trace
                Trace mutated = mutateOneRealValue(forge, rules, rng);
                Verdict v = new TraceComparator(rules).compare(forge, mutated);
                trialCaught = (v.outcome() == Verdict.Outcome.FAIL);
                if (!trialCaught) {
                    System.err.println("[RandomCheck] Trial " + trial + " (VALUE) MISSED on " + forge.scenario());
                }
            } else if (op == 1) {
                delCount++;
                // Delete one random entry line: alternate between raw JSONL deletion (TraceReader)
                // and re-indexed missing entry (TraceComparator)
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
                // Swap two distinct entries within the same channel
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
        // Collect all non-IGNORE leaf paths across all entries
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
                        return; // Ignored values are intentionally allowed to differ within the same type
                    }
                    // For ALIAS, changing the JSON type or changing a repeated alias breaks comparison;
                    // skip unique single-occurrence ALIAS strings here unless we mutate type (which is always caught).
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
            // Mutate JSON type (e.g. string -> integer or array -> string), which ALIAS must still reject!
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
        CatalogReport patchRep = runMutationCatalog("patch-reverts", verifierDir.resolve("mutations.json"), parallel);
        CatalogReport advRep = runMutationCatalog("adversarial", verifierDir.resolve("adversarial-mutations.json"), parallel);
        RandomCheckReport randRep = runRandomTraceCheck(100, DEFAULT_SEED);

        JsonObject summary = new JsonObject();
        summary.addProperty("determinismPassed", det.passed);
        summary.addProperty("determinismRuns", det.runs);
        summary.addProperty("determinismZeroDiff", det.zeroDiffRuns);
        summary.addProperty("meanBoot1Ms", det.meanBoot1Ms);
        summary.addProperty("meanBoot2Ms", det.meanBoot2Ms);
        summary.add("meanScenarioMs", new GsonBuilder().create().toJsonTree(det.meanScenarioMs));
        summary.add("maxScenarioMs", new GsonBuilder().create().toJsonTree(det.maxScenarioMs));
        summary.addProperty("patchRevertsPassed", patchRep.passed);
        summary.addProperty("patchRevertsCaught", patchRep.caughtCount);
        summary.addProperty("patchRevertsExpected", patchRep.expectedCatchableCount);
        summary.addProperty("patchRevertsUnobservable", patchRep.unobservableCount);
        summary.addProperty("adversarialPassed", advRep.passed);
        summary.addProperty("adversarialCaught", advRep.caughtCount);
        summary.addProperty("adversarialExpected", advRep.expectedCatchableCount);
        summary.addProperty("randomCheckPassed", randRep.passed);
        summary.addProperty("randomCheckCaught", randRep.caught);
        summary.addProperty("randomCheckTotal", randRep.total);

        Path outFile = env.cacheDir().resolve("verify-all-summary.json");
        Files.writeString(outFile, new GsonBuilder().setPrettyPrinting().create().toJson(summary), StandardCharsets.UTF_8);
        System.out.println("[VerifyAll] Summary written to " + outFile);
        return det.passed && patchRep.passed && advRep.passed && randRep.passed;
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
