package io.github.lijiahua1024.rotcennoc.testmods.bow;

public final class BowProbeState {
    public static int preIsEmptyCalls = 0;
    public static int chargeStores = 0;
    public static boolean interrupt = false;
    public static int chargeOverride = Integer.MIN_VALUE;

    private BowProbeState() {
    }

    public static void reset() {
        preIsEmptyCalls = 0;
        chargeStores = 0;
        interrupt = false;
        chargeOverride = Integer.MIN_VALUE;
    }
}
