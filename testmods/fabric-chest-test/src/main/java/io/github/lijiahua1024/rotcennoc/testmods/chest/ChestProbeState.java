package io.github.lijiahua1024.rotcennoc.testmods.chest;

public final class ChestProbeState {
    public static int afterSetCalls = 0;

    private ChestProbeState() {
    }

    public static void reset() {
        afterSetCalls = 0;
    }
}
