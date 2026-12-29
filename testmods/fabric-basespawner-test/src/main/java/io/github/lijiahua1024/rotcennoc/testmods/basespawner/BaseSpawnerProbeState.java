package io.github.lijiahua1024.rotcennoc.testmods.basespawner;

public final class BaseSpawnerProbeState {
    public static int rulesRedirects = 0;
    public static int obstructionRedirects = 0;
    public static int collectiveHits = 0;

    private BaseSpawnerProbeState() {
    }

    public static void reset() {
        rulesRedirects = 0;
        obstructionRedirects = 0;
        collectiveHits = 0;
    }
}
