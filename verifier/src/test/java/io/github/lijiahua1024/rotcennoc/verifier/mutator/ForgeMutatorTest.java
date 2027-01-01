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

    private static final String MULTI_EDIT_PATCH = """
            --- a/Multi.java
            +++ b/Multi.java
            @@ -1,10 +1,12 @@
             class Multi {
                 int f(int x) {
            +        x = hook1(x);
                     int a = x + 1;
            -        int b = a * 2;
            +        int b = hook2(a);
                     int c = b + 3;
            +        c = hook3(c);
                     return c;
                 }
             }
            """;

    private static final String MULTI_PATCHED_SOURCE = """
            class Multi {
                int f(int x) {
                    x = hook1(x);
                    int a = x + 1;
                    int b = hook2(a);
                    int c = b + 3;
                    c = hook3(c);
                    return c;
                }
            }
            """;

    @Test
    void reversesOnlySingleEditInsideMultiEditHunk() {
        ForgeMutator.ReverseEditResult r1 = ForgeMutator.reverseUnifiedEditDetailed(
                "e1", MULTI_PATCHED_SOURCE, MULTI_EDIT_PATCH, 1, 1, null);
        assertEquals("""
                class Multi {
                    int f(int x) {
                        int a = x + 1;
                        int b = hook2(a);
                        int c = b + 3;
                        c = hook3(c);
                        return c;
                    }
                }
                """, r1.mutatedSource());
        assertEquals(java.util.List.of("        x = hook1(x);"), r1.removedForgeLines());
        assertEquals(java.util.List.of(), r1.restoredVanillaLines());

        ForgeMutator.ReverseEditResult r2 = ForgeMutator.reverseUnifiedEditDetailed(
                "e2", MULTI_PATCHED_SOURCE, MULTI_EDIT_PATCH, 1, 2, null);
        assertEquals("""
                class Multi {
                    int f(int x) {
                        x = hook1(x);
                        int a = x + 1;
                        int b = a * 2;
                        int c = b + 3;
                        c = hook3(c);
                        return c;
                    }
                }
                """, r2.mutatedSource());
        assertEquals(java.util.List.of("        int b = hook2(a);"), r2.removedForgeLines());
        assertEquals(java.util.List.of("        int b = a * 2;"), r2.restoredVanillaLines());

        ForgeMutator.ReverseEditResult r3 = ForgeMutator.reverseUnifiedEditDetailed(
                "e3", MULTI_PATCHED_SOURCE, MULTI_EDIT_PATCH, 1, 3, null);
        assertEquals("""
                class Multi {
                    int f(int x) {
                        x = hook1(x);
                        int a = x + 1;
                        int b = hook2(a);
                        int c = b + 3;
                        return c;
                    }
                }
                """, r3.mutatedSource());
    }

    @Test
    void disambiguatesDuplicateHunkByExpectedLine() {
        String patch = """
                --- a/Dup.java
                +++ b/Dup.java
                @@ -10,3 +10,4 @@
                 void m() {
                +    hook();
                     work();
                 }
                """;
        String source = """
                class Dup {
                    void m() {
                        hook();
                        work();
                    }
                    void filler1() {}
                    void filler2() {}
                    void filler3() {}
                    void filler4() {}
                    void m() {
                        hook();
                        work();
                    }
                }
                """;
        String rev = ForgeMutator.reverseUnifiedEdit("dup", source, patch, 1, 1, 11);
        assertEquals("""
                class Dup {
                    void m() {
                        hook();
                        work();
                    }
                    void filler1() {}
                    void filler2() {}
                    void filler3() {}
                    void filler4() {}
                    void m() {
                        work();
                    }
                }
                """, rev);
    }

    @Test
    void rejectsOutOfRangeEditIndexAndCategorizesCompileErrors() {
        assertThrows(IllegalArgumentException.class,
                () -> ForgeMutator.reverseUnifiedEdit("badEdit", MULTI_PATCHED_SOURCE, MULTI_EDIT_PATCH, 1, 4, null));
        assertThrows(IllegalArgumentException.class,
                () -> ForgeMutator.reverseUnifiedEdit("badHunk", MULTI_PATCHED_SOURCE, MULTI_EDIT_PATCH, 2, 1, null));
        assertEquals("missing_symbol_variable",
                AutoRevertGenerator.categorizeCompileErrors(java.util.List.of("line 100: cannot find symbol\n  symbol:   variable exp")));
        assertEquals("type_or_signature_mismatch",
                AutoRevertGenerator.categorizeCompileErrors(java.util.List.of("line 40: incompatible types: LootPool[] cannot be converted to List<LootPool>")));
        assertEquals("syntax_or_brace_mismatch",
                AutoRevertGenerator.categorizeCompileErrors(java.util.List.of("line 80: 'else' without 'if'")));
    }
}
