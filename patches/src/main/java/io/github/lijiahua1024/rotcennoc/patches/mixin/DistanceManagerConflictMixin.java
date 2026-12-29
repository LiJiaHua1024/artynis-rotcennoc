package io.github.lijiahua1024.rotcennoc.patches.mixin;

import io.github.lijiahua1024.rotcennoc.kernel.KernelConfig;
import io.github.lijiahua1024.rotcennoc.patches.bridge.DistanceTicketBridge;
import net.minecraft.server.level.DistanceManager;
import net.minecraft.server.level.Ticket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Task 23 distticket group (DistanceManager#m_140784_ / addTicket) conflict patch:
 * keeps the vanilla body so lithium's @Inject at the SortedArraySet.addOrGet INVOKE
 * (locals CAPTURE_FAILHARD) still resolves to a single site, and appends Forge's
 * forcedTickets registration at TAIL.
 */
@Mixin(value = DistanceManager.class, priority = 1500)
public abstract class DistanceManagerConflictMixin {
    @Inject(method = "addTicket(JLnet/minecraft/server/level/Ticket;)V", at = @At("TAIL"))
    private void artynis$addForcedTicket(long pos, Ticket<?> ticket, CallbackInfo ci) {
        if (!KernelConfig.isEnabled()) {
            return;
        }
        if (DistanceTicketBridge.isForceTicks(ticket)) {
            DistanceTicketBridge.addForcedTicket((DistanceManager) (Object) this, pos, ticket);
        }
    }
}
