package io.github.lijiahua1024.rotcennoc.testmods.blocks;

public final class BlocksProbeState {
    public static int redirectCalls = 0;
    public static int modifyArgCalls = 0;

    private BlocksProbeState() {
    }

    public static void reset() {
        redirectCalls = 0;
        modifyArgCalls = 0;
    }
}
