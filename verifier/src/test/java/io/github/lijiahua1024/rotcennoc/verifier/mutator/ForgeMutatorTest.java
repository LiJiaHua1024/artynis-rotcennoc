package io.github.lijiahua1024.rotcennoc.verifier.mutator;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ForgeMutatorTest {
    private static final String SAMPLE_PATCH = """
            --- a/Example.java
            +++ b/Example.java
            @@ -1,4 +1,5 @@
             class Example {
                 int f(int x) {
            +        x = hookA(x);
                     return x;
                 }
            @@ -10,4 +11,4 @@
                 int g(int y) {
            -        return y + 1;
            +        return hookB(y);
                 }
             }
            """;

    private static final String PATCHED_SOURCE = """
            class Example {
                int f(int x) {
                    x = hookA(x);
                    return x;
                }
                int g(int y) {
                    return hookB(y);
                }
            }
            """;

    @Test
    void reversesOnlySelectedHunk() {
        String revertedFirst = ForgeMutator.reverseUnifiedHunk("t1", PATCHED_SOURCE, SAMPLE_PATCH, 1);
        assertEquals("""
                class Example {
                    int f(int x) {
                        return x;
                    }
                    int g(int y) {
                        return hookB(y);
                    }
                }
                """, revertedFirst);

        String revertedSecond = ForgeMutator.reverseUnifiedHunk("t2", PATCHED_SOURCE, SAMPLE_PATCH, 2);
        assertEquals("""
                class Example {
                    int f(int x) {
                        x = hookA(x);
                        return x;
                    }
                    int g(int y) {
                        return y + 1;
                    }
                }
                """, revertedSecond);
    }

    @Test
    void rejectsOutOfRangeOrUnmatchedHunk() {
        assertThrows(IllegalArgumentException.class,
                () -> ForgeMutator.reverseUnifiedHunk("badIdx", PATCHED_SOURCE, SAMPLE_PATCH, 3));
        assertThrows(IllegalStateException.class,
                () -> ForgeMutator.reverseUnifiedHunk("missing", "class Other {}", SAMPLE_PATCH, 1));
    }
}
