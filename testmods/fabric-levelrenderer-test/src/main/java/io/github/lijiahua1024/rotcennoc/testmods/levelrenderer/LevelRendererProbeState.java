package io.github.lijiahua1024.rotcennoc.testmods.levelrenderer;

public final class LevelRendererProbeState {
    public static int hits = 0;

    private LevelRendererProbeState() {
    }

    public static void reset() {
        hits = 0;
    }
}
