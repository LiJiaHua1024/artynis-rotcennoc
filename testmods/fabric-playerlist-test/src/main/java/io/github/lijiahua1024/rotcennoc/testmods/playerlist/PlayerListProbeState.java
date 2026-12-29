package io.github.lijiahua1024.rotcennoc.testmods.playerlist;

public final class PlayerListProbeState {
    public static int injectCalls = 0;
    public static boolean listenerPresent = false;

    private PlayerListProbeState() {
    }

    public static void reset() {
        injectCalls = 0;
        listenerPresent = false;
    }
}
