package io.github.lijiahua1024.rotcennoc.verifier;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FastVerifierEngineTest {

    @Test
    void parityCheckPassesOnExactMatchAndNormalizesNoTracePaths() {
        List<VerifierSuiteMain.MutationOutcome> restart = List.of(
                new VerifierSuiteMain.MutationOutcome("P01a", "s01", "patch_revert", true,
                        "FAIL", "VALUE", "Channel server, entry 2: data/amountOut: 7.0f became 4.0f", true),
                new VerifierSuiteMain.MutationOutcome("P20", "s03", "unobservable", false,
                        "FAIL", "NO_TRACE", "No trace at /tmp/restart/P20/traces/s03_itemstack_caps.jsonl", true),
                new VerifierSuiteMain.MutationOutcome("P21", "s03", "unobservable", false,
                        "PASS", "NONE", "", true)
        );
        List<VerifierSuiteMain.MutationOutcome> fast = List.of(
                new VerifierSuiteMain.MutationOutcome("P01a", "s01", "patch_revert", true,
                        "FAIL", "VALUE", "Channel server, entry 2: data/amountOut: 7.0f became 4.0f", true),
                new VerifierSuiteMain.MutationOutcome("P20", "s03", "unobservable", false,
                        "FAIL", "NO_TRACE", "No trace at /tmp/fast-fallback/P20/traces/s03_itemstack_caps.jsonl", true),
                new VerifierSuiteMain.MutationOutcome("P21", "s03", "unobservable", false,
                        "PASS", "NONE", "", true)
        );

        FastVerifierEngine.ParityReport rep = FastVerifierEngine.compareRestartVsFast(restart, fast);
        assertTrue(rep.passed());
        assertEquals(3, rep.exactMatches());
        assertEquals(0, rep.mismatches());
    }

    @Test
    void parityCheckDetectsFirstDiffCauseOrOutcomeMismatch() {
        List<VerifierSuiteMain.MutationOutcome> restart = List.of(
                new VerifierSuiteMain.MutationOutcome("P01a", "s01", "patch_revert", true,
                        "FAIL", "VALUE", "Channel server, entry 2: data/amountOut: 7.0f became 4.0f", true),
                new VerifierSuiteMain.MutationOutcome("P20", "s03", "unobservable", false,
                        "FAIL", "NO_TRACE", "No trace at /tmp/a/s03.jsonl", true)
        );
        List<VerifierSuiteMain.MutationOutcome> fast = List.of(
                new VerifierSuiteMain.MutationOutcome("P01a", "s01", "patch_revert", true,
                        "FAIL", "VALUE", "Channel server, entry 3: data/health: 3.0f became 6.0f", true),
                new VerifierSuiteMain.MutationOutcome("P20", "s03", "unobservable", false,
                        "FAIL", "CRASHED", "Crashed: java.lang.StackOverflowError", false)
        );

        FastVerifierEngine.ParityReport rep = FastVerifierEngine.compareRestartVsFast(restart, fast);
        assertFalse(rep.passed());
        assertEquals(0, rep.exactMatches());
        assertEquals(2, rep.mismatches());
        assertTrue(rep.diffs().stream().anyMatch(d -> d.id().equals("P01a") && d.field().equals("firstDiff")));
        assertTrue(rep.diffs().stream().anyMatch(d -> d.id().equals("P20") && d.field().equals("cause")));
    }
}
