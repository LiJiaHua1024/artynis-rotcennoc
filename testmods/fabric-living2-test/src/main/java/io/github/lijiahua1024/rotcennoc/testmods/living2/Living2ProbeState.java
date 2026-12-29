package io.github.lijiahua1024.rotcennoc.testmods.living2;

public final class Living2ProbeState {
    public static int fallHeadCalls = 0;
    public static int fallStoreCalls = 0;
    public static int fallLastReceived = -1;
    public static int fallLastReturned = -1;
    public static boolean fallCancelHead = false;
    public static int fallOverrideDamage = -1;

    public static int effectStoreCalls = 0;
    public static boolean effectLastOldPresent = false;
    public static int effectLastNewAmplifier = -1;

    public static int completeBeforeCalls = 0;
    public static int completeAssignCalls = 0;
    public static int completeStoreCalls = 0;
    public static String completeLastAssigned = "NONE";
    public static String completeLastStored = "NONE";

    private Living2ProbeState() {
    }

    public static void resetFall() {
        fallHeadCalls = 0;
        fallStoreCalls = 0;
        fallLastReceived = -1;
        fallLastReturned = -1;
        fallCancelHead = false;
        fallOverrideDamage = -1;
    }

    public static void resetEffect() {
        effectStoreCalls = 0;
        effectLastOldPresent = false;
        effectLastNewAmplifier = -1;
    }

    public static void resetComplete() {
        completeBeforeCalls = 0;
        completeAssignCalls = 0;
        completeStoreCalls = 0;
        completeLastAssigned = "NONE";
        completeLastStored = "NONE";
    }
}
