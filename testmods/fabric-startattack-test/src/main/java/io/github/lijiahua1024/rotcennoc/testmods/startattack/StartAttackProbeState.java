package io.github.lijiahua1024.rotcennoc.testmods.startattack;

import net.minecraft.world.entity.LivingEntity;

public final class StartAttackProbeState {
    public static int modifyCalls = 0;
    public static int afterSetCalls = 0;
    public static boolean replace = false;
    public static boolean cancel = false;
    public static LivingEntity replacement = null;

    private StartAttackProbeState() {
    }

    public static void reset() {
        modifyCalls = 0;
        afterSetCalls = 0;
        replace = false;
        cancel = false;
        replacement = null;
    }
}
