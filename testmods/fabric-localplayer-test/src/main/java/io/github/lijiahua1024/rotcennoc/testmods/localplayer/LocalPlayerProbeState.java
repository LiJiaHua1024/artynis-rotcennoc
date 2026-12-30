package io.github.lijiahua1024.rotcennoc.testmods.localplayer;

public final class LocalPlayerProbeState {
    public static int hits = 0;

    private LocalPlayerProbeState() {
    }

    public static void reset() {
        hits = 0;
    }
}
