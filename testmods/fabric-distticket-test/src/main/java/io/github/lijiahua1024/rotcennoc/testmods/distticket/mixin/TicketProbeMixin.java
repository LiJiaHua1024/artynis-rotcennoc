package io.github.lijiahua1024.rotcennoc.testmods.distticket.mixin;

import io.github.lijiahua1024.rotcennoc.testmods.distticket.DistticketProbeState;
import net.minecraft.server.level.DistanceManager;
import net.minecraft.server.level.Ticket;
import net.minecraft.util.SortedArraySet;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.LocalCapture;

@Mixin(DistanceManager.class)
abstract class TicketProbeMixin {
    @Inject(
            method = "addTicket(JLnet/minecraft/server/level/Ticket;)V",
            at = @At(
                    value = "INVOKE",
                    shift = At.Shift.BEFORE,
                    target = "Lnet/minecraft/util/SortedArraySet;addOrGet(Ljava/lang/Object;)Ljava/lang/Object;"
            ),
            locals = LocalCapture.CAPTURE_FAILHARD
    )
    private void artynis$probeAddTicket(long position, Ticket<?> ticket, CallbackInfo ci,
                                        SortedArraySet<Ticket<?>> sortedArraySet, int i) {
        DistticketProbeState.calls++;
        DistticketProbeState.lastSetPresent = sortedArraySet != null;
        DistticketProbeState.lastJ = i;
        DistticketProbeState.lastTicketLevel = ticket.getTicketLevel();
    }
}
