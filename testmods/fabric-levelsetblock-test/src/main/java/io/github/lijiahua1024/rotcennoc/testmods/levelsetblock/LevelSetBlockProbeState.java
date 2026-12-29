package io.github.lijiahua1024.rotcennoc.testmods.levelsetblock;

public final class LevelSetBlockProbeState {
    public static int lithiumHits = 0;
    public static int c2meHits = 0;
    public static boolean chunkCaptured = false;
    public static boolean blockCaptured = false;
    public static boolean oldStatePresent = false;
    public static boolean newStatePresent = false;

    private LevelSetBlockProbeState() {
    }

    public static void reset() {
        lithiumHits = 0;
        c2meHits = 0;
        chunkCaptured = false;
        blockCaptured = false;
        oldStatePresent = false;
        newStatePresent = false;
    }
}
