package io.github.lijiahua1024.rotcennoc.testmods.levelchunk;

public final class LevelChunkProbeState {
    public static int overwriteCalls = 0;

    private LevelChunkProbeState() {
    }

    public static void reset() {
        overwriteCalls = 0;
    }
}
