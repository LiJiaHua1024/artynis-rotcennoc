package io.github.lijiahua1024.rotcennoc.verifier;

/**
 * Result of comparing one scenario.
 *
 * @param detail where the first difference is and what both sides recorded there
 */
public record Verdict(String scenario, Outcome outcome, Cause cause, String detail) {
    public enum Outcome {
        /** No difference in what was recorded. */
        PASS,
        /** The side under test differs from Forge. */
        FAIL,
        /** The Forge run itself is unusable, so nothing can be concluded. */
        INVALID
    }

    public enum Cause {
        NONE, VALUE, MISSING_ENTRY, EXTRA_ENTRY, SWAPPED, CRASHED, INCOMPLETE, NO_TRACE, HEADER, EMPTY
    }

    static Verdict pass(String scenario) {
        return new Verdict(scenario, Outcome.PASS, Cause.NONE, "");
    }

    static Verdict fail(String scenario, Cause cause, String detail) {
        return new Verdict(scenario, Outcome.FAIL, cause, detail);
    }

    static Verdict invalid(String scenario, Cause cause, String detail) {
        return new Verdict(scenario, Outcome.INVALID, cause, detail);
    }
}
