package net.minecraftforge.common;

import dev.artynis.pilot.probe.PilotProbeState;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;

import java.util.Locale;

/** Probe stub for ForgeHooks (exact Forge signatures used by S1 and S2). */
public class ForgeHooks {
    public static float onLivingHurt(LivingEntity entity, DamageSource src, float amount) {
        if (PilotProbeState.s1TargetUuid != null && PilotProbeState.s1TargetUuid.equals(entity.getUUID())) {
            if (PilotProbeState.s1CancelHurt) {
                PilotProbeState.s1Log.add(String.format(Locale.ROOT, "hurt(%.1f->cancel)", amount));
                return 0.0f;
            }
            if (PilotProbeState.s1OverrideHurt >= 0f) {
                PilotProbeState.s1Log.add(String.format(Locale.ROOT, "hurt(%.1f->%.1f)", amount, PilotProbeState.s1OverrideHurt));
                return PilotProbeState.s1OverrideHurt;
            }
            PilotProbeState.s1Log.add(String.format(Locale.ROOT, "hurt(%.1f->%.1f)", amount, amount));
        }
        return amount;
    }

    public static float onLivingDamage(LivingEntity entity, DamageSource src, float amount) {
        if (PilotProbeState.s1TargetUuid != null && PilotProbeState.s1TargetUuid.equals(entity.getUUID())) {
            if (PilotProbeState.s1CancelDamage) {
                PilotProbeState.s1Log.add(String.format(Locale.ROOT, "damage(%.1f->cancel)", amount));
                return 0.0f;
            }
            if (PilotProbeState.s1OverrideDamage >= 0f) {
                PilotProbeState.s1Log.add(String.format(Locale.ROOT, "damage(%.1f->%.1f)", amount, PilotProbeState.s1OverrideDamage));
                return PilotProbeState.s1OverrideDamage;
            }
            PilotProbeState.s1Log.add(String.format(Locale.ROOT, "damage(%.1f->%.1f)", amount, amount));
        }
        return amount;
    }

    public static int onBlockBreakEvent(Level world, GameType gameType, ServerPlayer entityPlayer, BlockPos pos) {
        if (PilotProbeState.s2WatchPos != null && PilotProbeState.s2WatchPos.equals(pos)) {
            PilotProbeState.s2BreakEventCount++;
            if (PilotProbeState.s2CancelBreak) {
                return -1;
            }
            if (PilotProbeState.s2ExpOverride >= 0) {
                return PilotProbeState.s2ExpOverride;
            }
        }
        return 0;
    }
}
