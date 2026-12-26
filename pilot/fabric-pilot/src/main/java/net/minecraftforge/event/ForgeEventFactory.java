package net.minecraftforge.event;

import dev.artynis.pilot.probe.PilotProbeState;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.Level;

import java.util.List;

/** Probe stub for ForgeEventFactory (exact Forge signatures used by S2 and S4). */
public class ForgeEventFactory {
    public static void onPlayerDestroyItem(Player player, ItemStack original, InteractionHand hand) {
        // Probe no-op
    }

    public static void onExplosionDetonate(Level level, Explosion explosion, List<Entity> list, double diameter) {
        if (PilotProbeState.s4WatchExplosion != null && PilotProbeState.s4WatchExplosion == explosion) {
            PilotProbeState.s4DetonateCount++;
            if (PilotProbeState.s4RemoveEntity != null) {
                list.remove(PilotProbeState.s4RemoveEntity);
            }
        }
    }
}
