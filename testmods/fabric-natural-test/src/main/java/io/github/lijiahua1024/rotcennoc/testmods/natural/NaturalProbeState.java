package io.github.lijiahua1024.rotcennoc.testmods.natural;

public final class NaturalProbeState {
    public static int hits = 0;

    private NaturalProbeState() {
    }

    public static void reset() {
        hits = 0;
    }
}
