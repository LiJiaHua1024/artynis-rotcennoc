package io.github.lijiahua1024.rotcennoc.testmods.misc2;

public final class Misc2ProbeState {
    public static int projectileInjects = 0;
    public static String projectileLastSlot = "NONE";
    public static boolean projectileOverride = false;

    public static int explodeStoreCalls = 0;
    public static int explodeInvokeCalls = 0;
    public static boolean explodeCancel = false;

    private Misc2ProbeState() {
    }

    public static void resetProjectile() {
        projectileInjects = 0;
        projectileLastSlot = "NONE";
        projectileOverride = false;
    }

    public static void resetExplode() {
        explodeStoreCalls = 0;
        explodeInvokeCalls = 0;
        explodeCancel = false;
    }
}
