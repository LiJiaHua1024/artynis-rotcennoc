package io.github.lijiahua1024.rotcennoc.testmods.explosion;

public final class ExplosionProbeState {
    public static int handlerCalls = 0;
    public static int lastListSize = -1;

    private ExplosionProbeState() {
    }

    public static void reset() {
        handlerCalls = 0;
        lastListSize = -1;
    }
}
