package io.github.lijiahua1024.rotcennoc.testmods.breathe;

public final class BreatheProbeState {
    public static int modifyCalls = 0;

    private BreatheProbeState() {
    }

    public static void reset() {
        modifyCalls = 0;
    }
}
