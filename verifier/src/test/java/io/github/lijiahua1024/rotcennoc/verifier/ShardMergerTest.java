package io.github.lijiahua1024.rotcennoc.verifier;

import io.github.lijiahua1024.rotcennoc.verifier.mutator.ForgeMutator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ShardMergerTest {

    @Test
    void shardSelectionPartitionsWithoutGapsOrOverlap() {
        List<Integer> all = List.of(1, 2, 3, 4, 5, 6, 7, 8, 9, 10);
        List<Integer> merged = new ArrayList<>();
        for (int i = 1; i <= 4; i++) {
            merged.addAll(new ShardMerger.ShardSpec(i, 4).select(all));
        }
        assertEquals(all.size(), merged.size());
        assertEquals(new HashSet<>(all), new HashSet<>(merged));
        assertThrows(IllegalArgumentException.class, () -> ShardMerger.ShardSpec.parse("0/4"));
        assertThrows(IllegalArgumentException.class, () -> ShardMerger.ShardSpec.parse("5/4"));
        assertThrows(IllegalArgumentException.class, () -> ShardMerger.ShardSpec.parse("bad"));
    }

    @Test
    void determinismMergeSucceedsWhenAllShardsCompleteAndPass(@TempDir Path dir) throws Exception {
        writeDeterminismShards(dir, 3, 6, -1, false);
        ShardMerger.MergedDeterminismReport rep = ShardMerger.mergeDeterminism(dir, 3, 6);
        assertTrue(rep.passed(), () -> "Unexpected errors: " + rep.errors());
        assertEquals(3, rep.foundShards());
        assertEquals(6, rep.zeroDiffRuns());
        assertEquals(6, rep.completedRuns());
    }

    @Test
    void determinismMergeFailsWhenOneShardIsMissing(@TempDir Path dir) throws Exception {
        writeDeterminismShards(dir, 3, 6, 2, false);
        ShardMerger.MergedDeterminismReport rep = ShardMerger.mergeDeterminism(dir, 3, 6);
        assertFalse(rep.passed());
        assertEquals(2, rep.foundShards());
        assertTrue(rep.errors().stream().anyMatch(e -> e.contains("Missing determinism shard file")));
    }

    @Test
    void determinismMergeFailsWhenShardFileIsEmpty(@TempDir Path dir) throws Exception {
        writeDeterminismShards(dir, 3, 6, -1, false);
        Files.writeString(dir.resolve("shard-1-of-3.json"), "", StandardCharsets.UTF_8);
        ShardMerger.MergedDeterminismReport rep = ShardMerger.mergeDeterminism(dir, 3, 6);
        assertFalse(rep.passed());
        assertTrue(rep.errors().stream().anyMatch(e -> e.contains("Empty determinism shard file")));
    }

    @Test
    void determinismMergeFailsWhenAnyRunHasDiff(@TempDir Path dir) throws Exception {
        writeDeterminismShards(dir, 3, 6, -1, true);
        ShardMerger.MergedDeterminismReport rep = ShardMerger.mergeDeterminism(dir, 3, 6);
        assertFalse(rep.passed());
        assertEquals(5, rep.zeroDiffRuns());
    }

    @Test
    void mutationMergeSucceedsWhenAllExpectedCaughtAndUnobservableClean(@TempDir Path dir) throws Exception {
        List<ForgeMutator.MutationSpec> specs = sampleSpecs();
        writeMutationShards(dir, "patch-reverts", specs, 2, -1, null);
        ShardMerger.MergedMutationReport rep = ShardMerger.mergeMutations("patch-reverts", specs, dir, 2);
        assertTrue(rep.passed(), () -> "Unexpected errors: " + rep.errors());
        assertEquals(3, rep.caughtCount());
        assertEquals(3, rep.expectedCatchableCount());
        assertEquals(1, rep.unobservableCount());
        assertEquals(0, rep.mislabeledCount());
    }

    @Test
    void mutationMergeFailsWhenShardIsDropped(@TempDir Path dir) throws Exception {
        List<ForgeMutator.MutationSpec> specs = sampleSpecs();
        writeMutationShards(dir, "patch-reverts", specs, 2, 2, null);
        ShardMerger.MergedMutationReport rep = ShardMerger.mergeMutations("patch-reverts", specs, dir, 2);
        assertFalse(rep.passed());
        assertEquals(1, rep.foundShards());
        assertTrue(rep.errors().stream().anyMatch(e -> e.contains("Missing patch-reverts shard file")));
    }

    @Test
    void mutationMergeFailsWhenBrokenMutationIsMislabeledAsNormal(@TempDir Path dir) throws Exception {
        List<ForgeMutator.MutationSpec> specs = sampleSpecs();
        // M4 is marked expectedCatchable=false (normal/unobservable), but verifier actually caught a diff!
        writeMutationShards(dir, "patch-reverts", specs, 2, -1, "M4_unobs");
        ShardMerger.MergedMutationReport rep = ShardMerger.mergeMutations("patch-reverts", specs, dir, 2);
        assertFalse(rep.passed());
        assertEquals(1, rep.mislabeledCount());
        assertTrue(rep.errors().stream().anyMatch(e -> e.contains("expectedCatchable=false")));
    }

    @Test
    void mutationMergeFailsWhenCatchableMutationIsMissed(@TempDir Path dir) throws Exception {
        List<ForgeMutator.MutationSpec> specs = sampleSpecs();
        writeMutationShards(dir, "patch-reverts", specs, 2, -1, "M1_catch");
        ShardMerger.MergedMutationReport rep = ShardMerger.mergeMutations("patch-reverts", specs, dir, 2);
        assertFalse(rep.passed());
        assertEquals(2, rep.caughtCount());
        assertTrue(rep.errors().stream().anyMatch(e -> e.contains("was NOT caught")));
    }

    @Test
    void clientDeterminismMergeAggregatesScreenshotMetricsAndRejectsMissingShard(@TempDir Path dir) throws Exception {
        for (int s = 1; s <= 2; s++) {
            ShardMerger.ShardSpec spec = new ShardMerger.ShardSpec(s, 2);
            List<Integer> assigned = spec.select(List.of(1, 2, 3, 4));
            List<ShardMerger.ClientDeterminismRunOutcome> outcomes = new ArrayList<>();
            for (int r : assigned) {
                ScreenshotComparator.ImageDiff img = new ScreenshotComparator.ImageDiff(
                        "c06_tooltip_render_color", "tooltip_gradient_custom", "screenshots/c06.png",
                        160, 120, 19200, 0, 0.0, 0, 0.0, true, "");
                ScreenshotComparator.DirectoryDiffReport sr = new ScreenshotComparator.DirectoryDiffReport(
                        1, 1, 0, 0.0, 0.0, true, List.of(img));
                outcomes.add(new ShardMerger.ClientDeterminismRunOutcome(
                        r, true, 0, 25000L, 20000.0, 3000.0, 2000.0,
                        Map.of("c06_tooltip_render_color", 45.0), sr, ""));
            }
            ShardMerger.writeClientDeterminismShard(dir.resolve(spec.fileName()),
                    new ShardMerger.ClientDeterminismShardFile(1, s, 2, 4, assigned, outcomes));
        }

        ShardMerger.MergedClientDeterminismReport ok = ShardMerger.mergeClientDeterminism(dir, 2, 4);
        assertTrue(ok.passed(), () -> "Unexpected errors: " + ok.errors());
        assertEquals(4, ok.zeroDiffRuns());
        assertEquals(4, ok.screenshotSummary().totalComparisons());
        assertEquals(4, ok.screenshotSummary().exactMatches());
        assertEquals(0, ok.screenshotSummary().maxChannelDiff());

        Files.delete(dir.resolve("shard-2-of-2.json"));
        ShardMerger.MergedClientDeterminismReport missing = ShardMerger.mergeClientDeterminism(dir, 2, 4);
        assertFalse(missing.passed());
        assertTrue(missing.errors().stream().anyMatch(e -> e.contains("Missing client determinism shard file")));
    }

    private static List<ForgeMutator.MutationSpec> sampleSpecs() {
        return List.of(
                new ForgeMutator.MutationSpec("M1_catch", "s01", "patch_revert", "server", "A", "d1", true, null, List.of()),
                new ForgeMutator.MutationSpec("M2_catch", "s02", "patch_revert", "server", "B", "d2", true, null, List.of()),
                new ForgeMutator.MutationSpec("M3_catch", "s03", "patch_revert", "server", "C", "d3", true, null, List.of()),
                new ForgeMutator.MutationSpec("M4_unobs", "s03", "unobservable", "server", "D", "d4", false, "reason", List.of())
        );
    }

    private static void writeDeterminismShards(Path dir, int totalShards, int totalRuns, int skipShard, boolean failRun3)
            throws Exception {
        List<Integer> all = new ArrayList<>();
        for (int i = 1; i <= totalRuns; i++) {
            all.add(i);
        }
        for (int s = 1; s <= totalShards; s++) {
            if (s == skipShard) {
                continue;
            }
            ShardMerger.ShardSpec spec = new ShardMerger.ShardSpec(s, totalShards);
            List<Integer> assigned = spec.select(all);
            List<ShardMerger.DeterminismRunOutcome> outcomes = new ArrayList<>();
            for (int r : assigned) {
                boolean fail = failRun3 && r == 3;
                outcomes.add(new ShardMerger.DeterminismRunOutcome(
                        r, !fail, fail ? 1 : 0, 1000L, 1000L,
                        Map.of("s01_living_hurt", 12.5), fail ? "diff at entry 0" : ""));
            }
            ShardMerger.writeDeterminismShard(dir.resolve(spec.fileName()),
                    new ShardMerger.DeterminismShardFile(1, s, totalShards, totalRuns, assigned, outcomes));
        }
    }

    private static void writeMutationShards(Path dir, String label, List<ForgeMutator.MutationSpec> specs,
                                            int totalShards, int skipShard, String flipId) throws Exception {
        for (int s = 1; s <= totalShards; s++) {
            if (s == skipShard) {
                continue;
            }
            ShardMerger.ShardSpec shard = new ShardMerger.ShardSpec(s, totalShards);
            List<ForgeMutator.MutationSpec> assigned = shard.select(specs);
            List<String> assignedIds = assigned.stream().map(ForgeMutator.MutationSpec::id).toList();
            List<VerifierSuiteMain.MutationOutcome> outcomes = new ArrayList<>();
            for (ForgeMutator.MutationSpec m : assigned) {
                boolean caught = m.expectedCatchable();
                if (m.id().equals(flipId)) {
                    caught = !caught;
                }
                boolean ok = m.expectedCatchable() ? caught : !caught;
                outcomes.add(new VerifierSuiteMain.MutationOutcome(
                        m.id(), m.scenario(), m.category(), m.expectedCatchable(),
                        caught ? "FAIL" : "PASS", caught ? "VALUE" : "NONE",
                        caught ? "diff" : "", ok));
            }
            ShardMerger.writeMutationShard(dir.resolve(shard.fileName()),
                    new ShardMerger.MutationShardFile(1, label, s, totalShards, specs.size(), assignedIds, outcomes));
        }
    }
}
