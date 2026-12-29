package artynis.exec;

import java.util.concurrent.atomic.AtomicLongArray;

/**
 * Bootstrap-classloader execution counter array invoked by {@code Task15MethodExecAgent}-instrumented
 * Minecraft target methods and {@code @MixinMerged} handler methods during Task 15 Item 4 world runs.
 * Contains zero non-JDK dependencies so it can be appended directly to the bootstrap classloader search.
 */
public final class Task15ExecCounter {
    public static final int MAX_SLOTS = 65536;
    private static final AtomicLongArray COUNTS = new AtomicLongArray(MAX_SLOTS);

    private Task15ExecCounter() {}

    public static void hit(int slot) {
        if (slot >= 0 && slot < MAX_SLOTS) {
            COUNTS.incrementAndGet(slot);
        }
    }

    public static long get(int slot) {
        if (slot >= 0 && slot < MAX_SLOTS) {
            return COUNTS.get(slot);
        }
        return 0L;
    }
}
