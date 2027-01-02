package io.github.lijiahua1024.rotcennoc.verifier;

import com.google.gson.GsonBuilder;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Compares two directories of traces, one file {@code <scenario>.jsonl} per scenario.
 *
 * <p>Exit code 0: every scenario passed. 1: at least one failed. 2: the result cannot be trusted.
 */
public final class CompareMain {
    private static final String SUFFIX = ".jsonl";

    private CompareMain() {
    }

    public static void main(String[] args) throws IOException {
        if (args.length != 5) {
            System.err.println("Usage: <scenarios.txt> <forge-dir> <actual-dir> <rules.json> <report.json>");
            System.exit(2);
        }
        try {
            IntermediaryClassNames actualMappings = Boolean.getBoolean("rotcennoc.remapIntermediary")
                    ? IntermediaryClassNames.loadDefaultRequired()
                    : IntermediaryClassNames.EMPTY;
            List<Verdict> verdicts = run(Path.of(args[0]), Path.of(args[1]), Path.of(args[2]), Path.of(args[3]),
                    actualMappings);
            Files.writeString(Path.of(args[4]),
                    new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create().toJson(verdicts), StandardCharsets.UTF_8);
            System.exit(exitCode(verdicts));
        } catch (IllegalArgumentException | IOException e) {
            System.err.println("Cannot compare: " + e);
            System.exit(2);
        }
    }

    static int exitCode(List<Verdict> verdicts) {
        if (verdicts.isEmpty() || verdicts.stream().anyMatch(v -> v.outcome() == Verdict.Outcome.INVALID)) {
            return 2;
        }
        return verdicts.stream().allMatch(v -> v.outcome() == Verdict.Outcome.PASS) ? 0 : 1;
    }

    static List<Verdict> run(Path scenarioList, Path forgeDir, Path actualDir, Path ruleFile) throws IOException {
        return run(scenarioList, forgeDir, actualDir, ruleFile, IntermediaryClassNames.EMPTY);
    }

    static List<Verdict> run(Path scenarioList, Path forgeDir, Path actualDir, Path ruleFile,
                             IntermediaryClassNames actualMappings) throws IOException {
        List<String> scenarios = Files.readAllLines(scenarioList, StandardCharsets.UTF_8).stream()
                .map(String::strip).filter(s -> !s.isEmpty() && !s.startsWith("#")).toList();
        Set<String> listed = new HashSet<>(scenarios);
        if (scenarios.isEmpty() || listed.size() != scenarios.size()) {
            throw new IllegalArgumentException("Scenario list is empty or has duplicates: " + scenarioList);
        }
        if (Files.isSameFile(forgeDir, actualDir)) {
            throw new IllegalArgumentException("Both sides point at the same directory: " + forgeDir);
        }
        List<Rule> rules = Rule.load(ruleFile);
        TraceComparator comparator = new TraceComparator(rules, actualMappings);

        List<Verdict> verdicts = new ArrayList<>();
        for (String scenario : scenarios) {
            verdicts.add(compareFiles(comparator, scenario, forgeDir.resolve(scenario + SUFFIX), actualDir.resolve(scenario + SUFFIX)));
        }
        // A scenario that ran but is not on the list would otherwise go unchecked.
        for (Path dir : List.of(forgeDir, actualDir)) {
            for (String name : traceNames(dir)) {
                if (!listed.contains(name)) {
                    verdicts.add(Verdict.invalid(name, Verdict.Cause.HEADER, "Trace is not on the scenario list: " + dir));
                }
            }
        }

        for (Verdict v : verdicts) {
            System.out.println(v.outcome() + " " + v.scenario()
                    + (v.outcome() == Verdict.Outcome.PASS ? "" : " [" + v.cause() + "]\n" + v.detail()));
        }
        int[] hits = comparator.ruleHits();
        for (int i = 0; i < hits.length; i++) {
            Rule rule = rules.get(i);
            System.out.println("Rule " + rule.mode() + " " + rule.kind() + ":" + rule.name() + " " + rule.path() + " matched "
                    + hits[i] + " fields" + (hits[i] == 0 ? " (unused, remove it)" : ""));
        }
        return verdicts;
    }

    private static Verdict compareFiles(TraceComparator comparator, String scenario, Path forgeFile, Path actualFile)
            throws IOException {
        if (!Files.exists(forgeFile)) {
            return Verdict.invalid(scenario, Verdict.Cause.NO_TRACE, "No Forge trace at " + forgeFile);
        }
        Trace forge;
        try {
            forge = TraceReader.read(forgeFile);
        } catch (TraceFormatException e) {
            return Verdict.invalid(scenario, Verdict.Cause.INCOMPLETE, "Forge trace: " + e.getMessage());
        }
        if (!forge.scenario().equals(scenario)) {
            return Verdict.invalid(scenario, Verdict.Cause.HEADER, "Forge trace belongs to scenario " + forge.scenario());
        }
        if (!Files.exists(actualFile)) {
            return Verdict.fail(scenario, Verdict.Cause.NO_TRACE, "No trace at " + actualFile);
        }
        try {
            return comparator.compare(forge, TraceReader.read(actualFile));
        } catch (TraceFormatException e) {
            return Verdict.fail(scenario, Verdict.Cause.INCOMPLETE, e.getMessage());
        }
    }

    private static List<String> traceNames(Path dir) throws IOException {
        try (Stream<Path> files = Files.list(dir)) {
            return files.map(f -> f.getFileName().toString()).filter(n -> n.endsWith(SUFFIX))
                    .map(n -> n.substring(0, n.length() - SUFFIX.length())).sorted().toList();
        }
    }
}
