package io.github.lijiahua1024.rotcennoc.testmods.rangedbow;

public final class RangedBowProbeState {
    public static int lookAtCalls = 0;

    private RangedBowProbeState() {
    }

    public static void reset() {
        lookAtCalls = 0;
    }
}
