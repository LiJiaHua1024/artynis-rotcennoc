package io.github.lijiahua1024.rotcennoc.testmods.catspawn;

import net.minecraft.core.BlockPos;

public final class CatspawnProbeState {
    public static int hits = 0;
    public static boolean lastEntityPresent = false;
    public static BlockPos lastPos = null;
    public static boolean cancel = false;

    private CatspawnProbeState() {
    }

    public static void reset() {
        hits = 0;
        lastEntityPresent = false;
        lastPos = null;
        cancel = false;
    }
}
