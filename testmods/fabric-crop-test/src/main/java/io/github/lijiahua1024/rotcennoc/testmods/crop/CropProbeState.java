package io.github.lijiahua1024.rotcennoc.testmods.crop;

public final class CropProbeState {
    public static int captureCalls = 0;
    public static int modifyCalls = 0;

    private CropProbeState() {
    }

    public static void reset() {
        captureCalls = 0;
        modifyCalls = 0;
    }
}
