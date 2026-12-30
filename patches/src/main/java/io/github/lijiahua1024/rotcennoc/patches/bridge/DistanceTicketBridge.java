package io.github.lijiahua1024.rotcennoc.patches.bridge;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.server.level.DistanceManager;
import net.minecraft.server.level.Ticket;
import net.minecraft.util.SortedArraySet;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Field;

/**
 * Task 23 distticket group bridge: registers a force-ticks Ticket into the
 * Forge-added DistanceManager#forcedTickets map without adding another
 * SortedArraySet.addOrGet INVOKE to the vanilla addTicket bytecode.
 */
public final class DistanceTicketBridge {
    private static volatile Field forcedTicketsField;
    private static volatile MethodHandle isForceTicks;

    private DistanceTicketBridge() {
    }

    public static boolean isForceTicks(Ticket<?> ticket) {
        try {
            MethodHandle mh = isForceTicks;
            if (mh == null) {
                mh = MethodHandles.publicLookup().findVirtual(
                        Ticket.class, "isForceTicks", MethodType.methodType(boolean.class));
                isForceTicks = mh;
            }
            return (boolean) mh.invokeExact(ticket);
        } catch (Throwable t) {
            if (t instanceof RuntimeException re) {
                throw re;
            }
            if (t instanceof Error err) {
                throw err;
            }
            throw new IllegalStateException("Failed to invoke Ticket#isForceTicks", t);
        }
    }

    @SuppressWarnings("unchecked")
    public static void addForcedTicket(DistanceManager manager, long pos, Ticket<?> ticket) {
        try {
            Field field = forcedTicketsField;
            if (field == null) {
                field = DistanceManager.class.getDeclaredField("forcedTickets");
                field.setAccessible(true);
                forcedTicketsField = field;
            }
            Long2ObjectOpenHashMap<SortedArraySet<Ticket<?>>> forced =
                    (Long2ObjectOpenHashMap<SortedArraySet<Ticket<?>>>) field.get(manager);
            SortedArraySet<Ticket<?>> tickets = forced.get(pos);
            if (tickets == null) {
                tickets = SortedArraySet.create(4);
                forced.put(pos, tickets);
            }
            tickets.addOrGet(ticket);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Failed to add forced ticket", e);
        }
    }
}
