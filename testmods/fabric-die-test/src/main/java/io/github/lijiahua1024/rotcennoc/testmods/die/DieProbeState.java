package io.github.lijiahua1024.rotcennoc.testmods.die;

public final class DieProbeState {
    public static int storeCalls = 0;
    public static int lastReceived = -1;
    public static int lastReturned = -1;
    public static boolean boost = false;

    private DieProbeState() {
    }

    public static void reset() {
        storeCalls = 0;
        lastReceived = -1;
        lastReturned = -1;
        boost = false;
    }
}
