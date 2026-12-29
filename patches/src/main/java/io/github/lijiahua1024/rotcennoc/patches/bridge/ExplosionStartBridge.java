package io.github.lijiahua1024.rotcennoc.patches.bridge;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.Level;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

/**
 * Task 23 misc2 group bridge: invokes Forge's ExplosionEvent.Start and EntityMobGriefing hooks.
 */
public final class ExplosionStartBridge {
    private static volatile MethodHandle onExplosionStart;
    private static volatile MethodHandle getMobGriefingEvent;

    private ExplosionStartBridge() {
    }

    public static boolean onExplosionStart(Level level, Explosion explosion) {
        try {
            MethodHandle mh = onExplosionStart;
            if (mh == null) {
                Class<?> factory = Class.forName("net.minecraftforge.event.ForgeEventFactory");
                mh = MethodHandles.publicLookup().findStatic(
                        factory, "onExplosionStart",
                        MethodType.methodType(boolean.class, Level.class, Explosion.class));
                onExplosionStart = mh;
            }
            return (boolean) mh.invokeExact(level, explosion);
        } catch (Throwable t) {
            throw fail(t, "Failed to invoke ForgeEventFactory#onExplosionStart");
        }
    }

    public static boolean getMobGriefingEvent(Level level, Entity entity) {
        try {
            MethodHandle mh = getMobGriefingEvent;
            if (mh == null) {
                Class<?> factory = Class.forName("net.minecraftforge.event.ForgeEventFactory");
                mh = MethodHandles.publicLookup().findStatic(
                        factory, "getMobGriefingEvent",
                        MethodType.methodType(boolean.class, Level.class, Entity.class));
                getMobGriefingEvent = mh;
            }
            return (boolean) mh.invokeExact(level, entity);
        } catch (Throwable t) {
            throw fail(t, "Failed to invoke ForgeEventFactory#getMobGriefingEvent");
        }
    }

    private static RuntimeException fail(Throwable t, String message) {
        if (t instanceof RuntimeException re) {
            return re;
        }
        if (t instanceof Error err) {
            throw err;
        }
        return new IllegalStateException(message, t);
    }
}
