package io.github.lijiahua1024.rotcennoc.testmods.pickup;

public final class PickupProbeState {
    public static int preCalls = 0;
    public static int postCalls = 0;
    public static boolean cancel = false;
    public static int lastCacheCount = -1;

    private PickupProbeState() {
    }

    public static void reset() {
        preCalls = 0;
        postCalls = 0;
        cancel = false;
        lastCacheCount = -1;
    }
}
