package io.github.lijiahua1024.rotcennoc.testmods.breakspeed;

/** Toggle used by the probe mixin to simulate a mod interrupting the break speed event. */
public final class BreakSpeedProbeState {
    public static boolean interrupt = false;

    private BreakSpeedProbeState() {
    }
}
