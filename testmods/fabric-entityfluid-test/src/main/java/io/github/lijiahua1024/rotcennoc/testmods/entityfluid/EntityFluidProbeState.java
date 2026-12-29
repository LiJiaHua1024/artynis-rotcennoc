package io.github.lijiahua1024.rotcennoc.testmods.entityfluid;

public final class EntityFluidProbeState {
    public static int injectCalls = 0;

    private EntityFluidProbeState() {
    }

    public static void reset() {
        injectCalls = 0;
    }
}
