package io.github.lijiahua1024.rotcennoc.testmods.phantom;

public final class PhantomProbeState {
    public static int hits = 0;
    public static boolean cancel = false;

    private PhantomProbeState() {
    }

    public static void reset() {
        hits = 0;
        cancel = false;
    }
}
