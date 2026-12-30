package io.github.lijiahua1024.rotcennoc.testmods.distticket;

public final class DistticketProbeState {
    public static int calls = 0;
    public static boolean lastSetPresent = false;
    public static int lastJ = -1;
    public static int lastTicketLevel = -1;

    private DistticketProbeState() {
    }

    public static void reset() {
        calls = 0;
        lastSetPresent = false;
        lastJ = -1;
        lastTicketLevel = -1;
    }
}
