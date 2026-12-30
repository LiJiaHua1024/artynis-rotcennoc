package io.github.lijiahua1024.rotcennoc.testmods.chunkmap;

public final class ChunkMapProbeState {
    public static int overwriteCalls = 0;
    public static boolean lastChunkPresent = false;

    private ChunkMapProbeState() {
    }

    public static void reset() {
        overwriteCalls = 0;
        lastChunkPresent = false;
    }
}
