package io.github.lijiahua1024.rotcennoc.verifier;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonSyntaxException;
import io.github.lijiahua1024.rotcennoc.verifier.mutator.ForgeMutator;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Deterministic sharding and strict shard aggregation for determinism runs and mutation catalogs.
 * Any missing shard, unreadable/empty shard, missing item, duplicate item, or failed/mislabeled item
 * causes aggregation to fail.
 */
public final class ShardMerger {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    private ShardMerger() {
    }

    public record ShardSpec(int index, int total) {
        public ShardSpec {
            if (total < 1 || index < 1 || index > total) {
                throw new IllegalArgumentException("Invalid shard " + index + "/" + total + " (require 1 <= index <= total)");
            }
        }

        public static ShardSpec parse(String raw) {
            if (raw == null || raw.isBlank()) {
                throw new IllegalArgumentException("Empty shard specification");
            }
            String[] parts = raw.trim().split("/");
            if (parts.length != 2) {
                throw new IllegalArgumentException("Invalid shard '" + raw + "'; expected <index>/<total>");
            }
            int idx = Integer.parseInt(parts[0].trim());
            int tot = Integer.parseInt(parts[1].trim());
            return new ShardSpec(idx, tot);
        }

        public <T> List<T> select(List<T> all) {
            List<T> out = new ArrayList<>();
            for (int i = 0; i < all.size(); i++) {
                if ((i % total) == (index - 1)) {
                    out.add(all.get(i));
                }
            }
            return out;
        }

        public String fileName() {
            return shardFileName(index, total);
        }
    }

    public static String shardFileName(int index, int total) {
        return String.format(Locale.ROOT, "shard-%d-of-%d.json", index, total);
    }

    // ==================== DETERMINISM SHARDING ====================

    public record DeterminismRunOutcome(
            int runIndex,
            boolean passed,
            int exitCode,
            long boot1WallMs,
            long boot2WallMs,
            Map<String, Double> scenarioMs,
            String failure
    ) {
    }

    public record DeterminismShardFile(
            int schemaVersion,
            int shardIndex,
            int shardTotal,
            int totalRuns,
            List<Integer> assignedRuns,
            List<DeterminismRunOutcome> results
    ) {
    }

    public record MergedDeterminismReport(
            boolean passed,
            int expectedShards,
            int foundShards,
            int expectedRuns,
            int completedRuns,
            int zeroDiffRuns,
            double meanBoot1Ms,
            double meanBoot2Ms,
            Map<String, Double> meanScenarioMs,
            Map<String, Double> maxScenarioMs,
            List<String> errors,
            List<DeterminismRunOutcome> results
    ) {
    }

    public static void writeDeterminismShard(Path file, DeterminismShardFile payload) throws IOException {
        Files.createDirectories(file.getParent());
        Files.writeString(file, GSON.toJson(payload), StandardCharsets.UTF_8);
    }

    public static MergedDeterminismReport mergeDeterminism(Path shardsDir, int expectedShards, int expectedRuns)
            throws IOException {
        List<String> errors = new ArrayList<>();
        if (expectedShards < 1) {
            errors.add("expectedShards must be >= 1, got " + expectedShards);
        }
        if (expectedRuns < 1) {
            errors.add("expectedRuns must be >= 1, got " + expectedRuns);
        }

        int foundShards = 0;
        Map<Integer, DeterminismRunOutcome> byRun = new HashMap<>();

        for (int idx = 1; idx <= expectedShards; idx++) {
            Path file = shardsDir.resolve(shardFileName(idx, expectedShards));
            if (!Files.exists(file)) {
                errors.add("Missing determinism shard file: " + file.getFileName());
                continue;
            }
            String text = Files.readString(file, StandardCharsets.UTF_8).strip();
            if (text.isEmpty()) {
                errors.add("Empty determinism shard file: " + file.getFileName());
                continue;
            }
            DeterminismShardFile shard;
            try {
                shard = GSON.fromJson(text, DeterminismShardFile.class);
            } catch (JsonSyntaxException e) {
                errors.add("Corrupt JSON in " + file.getFileName() + ": " + e.getMessage());
                continue;
            }
            if (shard == null) {
                errors.add("Null payload in " + file.getFileName());
                continue;
            }
            if (shard.shardIndex() != idx || shard.shardTotal() != expectedShards) {
                errors.add("Shard metadata mismatch in " + file.getFileName()
                        + ": got " + shard.shardIndex() + "/" + shard.shardTotal()
                        + ", expected " + idx + "/" + expectedShards);
                continue;
            }
            if (shard.totalRuns() != expectedRuns) {
                errors.add("Shard " + idx + "/" + expectedShards + " totalRuns=" + shard.totalRuns()
                        + " != expectedRuns=" + expectedRuns);
                continue;
            }
            if (shard.results() == null || shard.assignedRuns() == null) {
                errors.add("Shard " + idx + "/" + expectedShards + " missing results/assignedRuns");
                continue;
            }
            foundShards++;

            Set<Integer> expectedAssigned = new HashSet<>(shard.assignedRuns());
            Set<Integer> actualAssigned = new HashSet<>();
            for (DeterminismRunOutcome r : shard.results()) {
                actualAssigned.add(r.runIndex());
                if (r.runIndex() < 1 || r.runIndex() > expectedRuns) {
                    errors.add("Out-of-range runIndex " + r.runIndex() + " in " + file.getFileName());
                    continue;
                }
                if (byRun.putIfAbsent(r.runIndex(), r) != null) {
                    errors.add("Duplicate runIndex " + r.runIndex() + " across shards");
                }
            }
            if (!expectedAssigned.equals(actualAssigned)) {
                errors.add("Shard " + idx + "/" + expectedShards + " assignedRuns mismatch: expected="
                        + expectedAssigned + " actual=" + actualAssigned);
            }
        }

        List<DeterminismRunOutcome> ordered = new ArrayList<>();
        int zeroDiff = 0;
        List<Long> boot1List = new ArrayList<>();
        List<Long> boot2List = new ArrayList<>();
        Map<String, List<Double>> scenTimings = new LinkedHashMap<>();

        for (int run = 1; run <= expectedRuns; run++) {
            DeterminismRunOutcome r = byRun.get(run);
            if (r == null) {
                errors.add("Missing determinism run #" + run);
                continue;
            }
            ordered.add(r);
            boot1List.add(r.boot1WallMs());
            boot2List.add(r.boot2WallMs());
            if (r.scenarioMs() != null) {
                r.scenarioMs().forEach((k, v) -> scenTimings.computeIfAbsent(k, x -> new ArrayList<>()).add(v));
            }
            if (r.passed() && r.exitCode() == 0) {
                zeroDiff++;
            } else {
                errors.add("Determinism run #" + run + " failed (exit=" + r.exitCode() + "): "
                        + (r.failure() != null ? r.failure() : "<no detail>"));
            }
        }

        Map<String, Double> meanScen = new LinkedHashMap<>();
        Map<String, Double> maxScen = new LinkedHashMap<>();
        for (Map.Entry<String, List<Double>> e : scenTimings.entrySet()) {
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
        boolean passed = errors.isEmpty() && foundShards == expectedShards && ordered.size() == expectedRuns
                && zeroDiff == expectedRuns;
        return new MergedDeterminismReport(
                passed, expectedShards, foundShards, expectedRuns, ordered.size(), zeroDiff,
                meanB1, meanB2, meanScen, maxScen, errors, ordered);
    }

    // ==================== MUTATION CATALOG SHARDING ====================

    public record MutationShardFile(
            int schemaVersion,
            String label,
            int shardIndex,
            int shardTotal,
            int totalItems,
            List<String> assignedIds,
            List<VerifierSuiteMain.MutationOutcome> outcomes
    ) {
    }

    public record MergedMutationReport(
            boolean passed,
            String label,
            int expectedShards,
            int foundShards,
            int total,
            int expectedCatchableCount,
            int caughtCount,
            int unobservableCount,
            int mislabeledCount,
            int errorCount,
            List<String> errors,
            List<VerifierSuiteMain.MutationOutcome> outcomes
    ) {
    }

    public static void writeMutationShard(Path file, MutationShardFile payload) throws IOException {
        Files.createDirectories(file.getParent());
        Files.writeString(file, GSON.toJson(payload), StandardCharsets.UTF_8);
    }

    public static MergedMutationReport mergeMutations(
            String label, List<ForgeMutator.MutationSpec> catalogSpecs, Path shardsDir, int expectedShards)
            throws IOException {
        List<String> errors = new ArrayList<>();
        if (expectedShards < 1) {
            errors.add("expectedShards must be >= 1, got " + expectedShards);
        }

        Map<String, ForgeMutator.MutationSpec> specById = new LinkedHashMap<>();
        for (ForgeMutator.MutationSpec spec : catalogSpecs) {
            specById.put(spec.id(), spec);
        }

        int foundShards = 0;
        Map<String, VerifierSuiteMain.MutationOutcome> byId = new HashMap<>();

        for (int idx = 1; idx <= expectedShards; idx++) {
            Path file = shardsDir.resolve(shardFileName(idx, expectedShards));
            if (!Files.exists(file)) {
                errors.add("Missing " + label + " shard file: " + file.getFileName());
                continue;
            }
            String text = Files.readString(file, StandardCharsets.UTF_8).strip();
            if (text.isEmpty()) {
                errors.add("Empty " + label + " shard file: " + file.getFileName());
                continue;
            }
            MutationShardFile shard;
            try {
                shard = GSON.fromJson(text, MutationShardFile.class);
            } catch (JsonSyntaxException e) {
                errors.add("Corrupt JSON in " + file.getFileName() + ": " + e.getMessage());
                continue;
            }
            if (shard == null) {
                errors.add("Null payload in " + file.getFileName());
                continue;
            }
            if (shard.shardIndex() != idx || shard.shardTotal() != expectedShards) {
                errors.add("Shard metadata mismatch in " + file.getFileName()
                        + ": got " + shard.shardIndex() + "/" + shard.shardTotal()
                        + ", expected " + idx + "/" + expectedShards);
                continue;
            }
            if (shard.label() != null && !shard.label().equals(label)) {
                errors.add("Shard label mismatch in " + file.getFileName()
                        + ": got '" + shard.label() + "', expected '" + label + "'");
                continue;
            }
            if (shard.outcomes() == null || shard.assignedIds() == null) {
                errors.add("Shard " + idx + "/" + expectedShards + " missing outcomes/assignedIds");
                continue;
            }
            foundShards++;

            Set<String> expectedIds = new HashSet<>(shard.assignedIds());
            Set<String> actualIds = new HashSet<>();
            for (VerifierSuiteMain.MutationOutcome mo : shard.outcomes()) {
                actualIds.add(mo.id());
                if (!specById.containsKey(mo.id())) {
                    errors.add("Unknown mutation id '" + mo.id() + "' in " + file.getFileName());
                    continue;
                }
                if (byId.putIfAbsent(mo.id(), mo) != null) {
                    errors.add("Duplicate mutation id '" + mo.id() + "' across shards");
                }
            }
            if (!expectedIds.equals(actualIds)) {
                errors.add("Shard " + idx + "/" + expectedShards + " assignedIds mismatch: expected="
                        + expectedIds + " actual=" + actualIds);
            }
        }

        List<VerifierSuiteMain.MutationOutcome> ordered = new ArrayList<>();
        int catchable = 0;
        int caught = 0;
        int unobs = 0;
        int mislabeled = 0;
        int errCount = 0;

        for (ForgeMutator.MutationSpec spec : catalogSpecs) {
            VerifierSuiteMain.MutationOutcome mo = byId.get(spec.id());
            if (mo == null) {
                errors.add("Missing outcome for mutation " + spec.id());
                continue;
            }
            ordered.add(mo);
            if (mo.expectedCatchable() != spec.expectedCatchable()) {
                errors.add("Mutation " + spec.id() + " expectedCatchable mismatch between catalog and shard");
            }
            if ("ERROR".equals(mo.outcome())) {
                errCount++;
                errors.add("Mutation " + spec.id() + " errored: " + mo.cause() + " " + mo.firstDiff());
            }
            if (spec.expectedCatchable()) {
                catchable++;
                if (mo.ok()) {
                    caught++;
                } else {
                    errors.add("Catchable mutation " + spec.id() + " was NOT caught: "
                            + mo.outcome() + " [" + mo.cause() + "] " + mo.firstDiff());
                }
            } else {
                unobs++;
                if (!mo.ok()) {
                    mislabeled++;
                    errors.add("Mutation " + spec.id()
                            + " marked expectedCatchable=false (normal/unobservable) but was CAUGHT: "
                            + mo.outcome() + " [" + mo.cause() + "] " + mo.firstDiff());
                }
            }
        }

        ordered.sort(Comparator.comparingInt(o -> {
            int i = 0;
            for (ForgeMutator.MutationSpec s : catalogSpecs) {
                if (s.id().equals(o.id())) {
                    return i;
                }
                i++;
            }
            return Integer.MAX_VALUE;
        }));

        boolean passed = errors.isEmpty()
                && foundShards == expectedShards
                && ordered.size() == catalogSpecs.size()
                && caught == catchable
                && mislabeled == 0
                && errCount == 0;
        return new MergedMutationReport(
                passed, label, expectedShards, foundShards, catalogSpecs.size(),
                catchable, caught, unobs, mislabeled, errCount, errors, ordered);
    }

    public static String toJson(Object obj) {
        return GSON.toJson(obj);
    }

    // ==================== CLIENT DETERMINISM SHARDING (WITH SCREENSHOT ERRORS) ====================

    public record ClientDeterminismRunOutcome(
            int runIndex,
            boolean passed,
            int exitCode,
            long wallMs,
            double startupMs,
            double scenariosMs,
            double shutdownMs,
            Map<String, Double> scenarioMs,
            ScreenshotComparator.DirectoryDiffReport screenshots,
            String failure
    ) {
    }

    public record ClientDeterminismShardFile(
            int schemaVersion,
            int shardIndex,
            int shardTotal,
            int totalRuns,
            List<Integer> assignedRuns,
            List<ClientDeterminismRunOutcome> results
    ) {
    }

    public record ScreenshotAggregate(
            int totalComparisons,
            int exactMatches,
            int maxChannelDiff,
            double maxPixelDiffRatio,
            double maxMeanAbsChannelError,
            Map<String, Integer> perShotMaxChannelDiff,
            Map<String, Double> perShotMaxMeanAbsError
    ) {
    }

    public record MergedClientDeterminismReport(
            boolean passed,
            int expectedShards,
            int foundShards,
            int expectedRuns,
            int completedRuns,
            int zeroDiffRuns,
            double meanWallMs,
            double meanStartupMs,
            double meanScenariosMs,
            Map<String, Double> meanScenarioMs,
            Map<String, Double> maxScenarioMs,
            ScreenshotAggregate screenshotSummary,
            List<String> errors,
            List<ClientDeterminismRunOutcome> results
    ) {
    }

    public static void writeClientDeterminismShard(Path file, ClientDeterminismShardFile payload) throws IOException {
        Files.createDirectories(file.getParent());
        Files.writeString(file, GSON.toJson(payload), StandardCharsets.UTF_8);
    }

    public static MergedClientDeterminismReport mergeClientDeterminism(
            Path shardsDir, int expectedShards, int expectedRuns) throws IOException {
        List<String> errors = new ArrayList<>();
        if (expectedShards < 1) {
            errors.add("expectedShards must be >= 1, got " + expectedShards);
        }
        if (expectedRuns < 1) {
            errors.add("expectedRuns must be >= 1, got " + expectedRuns);
        }

        int foundShards = 0;
        Map<Integer, ClientDeterminismRunOutcome> byRun = new HashMap<>();

        for (int idx = 1; idx <= expectedShards; idx++) {
            Path file = shardsDir.resolve(shardFileName(idx, expectedShards));
            if (!Files.exists(file)) {
                errors.add("Missing client determinism shard file: " + file.getFileName());
                continue;
            }
            String text = Files.readString(file, StandardCharsets.UTF_8).strip();
            if (text.isEmpty()) {
                errors.add("Empty client determinism shard file: " + file.getFileName());
                continue;
            }
            ClientDeterminismShardFile shard;
            try {
                shard = GSON.fromJson(text, ClientDeterminismShardFile.class);
            } catch (JsonSyntaxException e) {
                errors.add("Corrupt JSON in " + file.getFileName() + ": " + e.getMessage());
                continue;
            }
            if (shard == null) {
                errors.add("Null payload in " + file.getFileName());
                continue;
            }
            if (shard.shardIndex() != idx || shard.shardTotal() != expectedShards) {
                errors.add("Shard metadata mismatch in " + file.getFileName()
                        + ": got " + shard.shardIndex() + "/" + shard.shardTotal()
                        + ", expected " + idx + "/" + expectedShards);
                continue;
            }
            if (shard.totalRuns() != expectedRuns) {
                errors.add("Shard " + idx + "/" + expectedShards + " totalRuns=" + shard.totalRuns()
                        + " != expectedRuns=" + expectedRuns);
                continue;
            }
            if (shard.results() == null || shard.assignedRuns() == null) {
                errors.add("Shard " + idx + "/" + expectedShards + " missing results/assignedRuns");
                continue;
            }
            foundShards++;

            Set<Integer> expectedAssigned = new HashSet<>(shard.assignedRuns());
            Set<Integer> actualAssigned = new HashSet<>();
            for (ClientDeterminismRunOutcome r : shard.results()) {
                actualAssigned.add(r.runIndex());
                if (r.runIndex() < 1 || r.runIndex() > expectedRuns) {
                    errors.add("Out-of-range runIndex " + r.runIndex() + " in " + file.getFileName());
                    continue;
                }
                if (byRun.putIfAbsent(r.runIndex(), r) != null) {
                    errors.add("Duplicate runIndex " + r.runIndex() + " across shards");
                }
            }
            if (!expectedAssigned.equals(actualAssigned)) {
                errors.add("Shard " + idx + "/" + expectedShards + " assignedRuns mismatch: expected="
                        + expectedAssigned + " actual=" + actualAssigned);
            }
        }

        List<ClientDeterminismRunOutcome> ordered = new ArrayList<>();
        int zeroDiff = 0;
        List<Long> wallList = new ArrayList<>();
        List<Double> startupList = new ArrayList<>();
        List<Double> scensList = new ArrayList<>();
        Map<String, List<Double>> scenTimings = new LinkedHashMap<>();

        int totalShotComp = 0;
        int exactShotComp = 0;
        int maxShotCh = 0;
        double maxShotRatio = 0.0;
        double maxShotMean = 0.0;
        Map<String, Integer> perShotMaxCh = new LinkedHashMap<>();
        Map<String, Double> perShotMaxMean = new LinkedHashMap<>();

        for (int run = 1; run <= expectedRuns; run++) {
            ClientDeterminismRunOutcome r = byRun.get(run);
            if (r == null) {
                errors.add("Missing client determinism run #" + run);
                continue;
            }
            ordered.add(r);
            wallList.add(r.wallMs());
            startupList.add(r.startupMs());
            scensList.add(r.scenariosMs());
            if (r.scenarioMs() != null) {
                r.scenarioMs().forEach((k, v) -> scenTimings.computeIfAbsent(k, x -> new ArrayList<>()).add(v));
            }
            if (r.screenshots() != null) {
                ScreenshotComparator.DirectoryDiffReport sr = r.screenshots();
                totalShotComp += sr.totalScreenshots();
                exactShotComp += sr.exactMatches();
                if (sr.maxChannelDiff() > maxShotCh) {
                    maxShotCh = sr.maxChannelDiff();
                }
                if (sr.maxPixelDiffRatio() > maxShotRatio) {
                    maxShotRatio = sr.maxPixelDiffRatio();
                }
                if (sr.maxMeanAbsChannelError() > maxShotMean) {
                    maxShotMean = sr.maxMeanAbsChannelError();
                }
                if (sr.diffs() != null) {
                    for (ScreenshotComparator.ImageDiff d : sr.diffs()) {
                        String key = d.scenario() + ":" + d.name();
                        perShotMaxCh.merge(key, d.maxChannelDiff(), Math::max);
                        perShotMaxMean.merge(key, d.meanAbsChannelError(), Math::max);
                    }
                }
            }
            if (r.passed() && r.exitCode() == 0) {
                zeroDiff++;
            } else {
                errors.add("Client determinism run #" + run + " failed (exit=" + r.exitCode() + "): "
                        + (r.failure() != null ? r.failure() : "<no detail>"));
            }
        }

        Map<String, Double> meanScen = new LinkedHashMap<>();
        Map<String, Double> maxScen = new LinkedHashMap<>();
        for (Map.Entry<String, List<Double>> e : scenTimings.entrySet()) {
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
        double meanWall = wallList.stream().mapToLong(Long::longValue).average().orElse(0.0);
        double meanStart = startupList.stream().mapToDouble(Double::doubleValue).average().orElse(0.0);
        double meanScens = scensList.stream().mapToDouble(Double::doubleValue).average().orElse(0.0);
        ScreenshotAggregate shotAgg = new ScreenshotAggregate(
                totalShotComp, exactShotComp, maxShotCh, maxShotRatio, maxShotMean, perShotMaxCh, perShotMaxMean);

        boolean passed = errors.isEmpty() && foundShards == expectedShards
                && ordered.size() == expectedRuns && zeroDiff == expectedRuns;
        return new MergedClientDeterminismReport(
                passed, expectedShards, foundShards, expectedRuns, ordered.size(), zeroDiff,
                meanWall, meanStart, meanScens, meanScen, maxScen, shotAgg, errors, ordered);
    }
}
