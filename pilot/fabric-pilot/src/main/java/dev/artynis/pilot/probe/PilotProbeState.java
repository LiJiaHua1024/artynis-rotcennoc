package dev.artynis.pilot.probe;

import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Explosion;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Shared probe state controlling Forge-API probe stubs and recording observed calls.
 */
public final class PilotProbeState {
    private PilotProbeState() {}

    // S1: LivingEntity.actuallyHurt
    public static UUID s1TargetUuid = null;
    public static final List<String> s1Log = new ArrayList<>();
    public static float s1OverrideHurt = -1f;
    public static boolean s1CancelHurt = false;
    public static float s1OverrideDamage = -1f;
    public static boolean s1CancelDamage = false;

    // S2: ServerPlayerGameMode.destroyBlock
    public static BlockPos s2WatchPos = null;
    public static boolean s2CancelBreak = false;
    public static int s2ExpOverride = -1;
    public static int s2BreakEventCount = 0;

    // S3: ItemStack CapabilityProvider init tracking
    public static int s3CtorSuperCalls = 0;
    public static int s3GatherCapCalls = 0;
    public static boolean s3TrackEnabled = false;

    // S4: Explosion
    public static Explosion s4WatchExplosion = null;
    public static Entity s4RemoveEntity = null;
    public static int s4DetonateCount = 0;
    public static int s4CanDropCount = 0;
    public static int s4OnBlockExplodedCount = 0;
    public static BlockPos s4WatchBlockPos = null;

    public static void resetS1() {
        s1TargetUuid = null;
        s1Log.clear();
        s1OverrideHurt = -1f;
        s1CancelHurt = false;
        s1OverrideDamage = -1f;
        s1CancelDamage = false;
    }

    public static void resetS2() {
        s2WatchPos = null;
        s2CancelBreak = false;
        s2ExpOverride = -1;
        s2BreakEventCount = 0;
    }

    public static void resetS4() {
        s4WatchExplosion = null;
        s4RemoveEntity = null;
        s4DetonateCount = 0;
        s4CanDropCount = 0;
        s4OnBlockExplodedCount = 0;
        s4WatchBlockPos = null;
    }
}
