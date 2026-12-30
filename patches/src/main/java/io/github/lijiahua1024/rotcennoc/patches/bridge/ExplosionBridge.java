package io.github.lijiahua1024.rotcennoc.patches.bridge;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.Level;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.List;

/**
 * Task 23 explosion group bridge: invokes Forge's
 * {@code ForgeEventFactory#onExplosionDetonate(Level, Explosion, List, double)}.
 */
public final class ExplosionBridge {
    private static volatile MethodHandle onExplosionDetonate;

    private ExplosionBridge() {
    }

    public static void onExplosionDetonate(Level level, Explosion explosion, List<Entity> entities, double diameter) {
        try {
            MethodHandle mh = onExplosionDetonate;
            if (mh == null) {
                Class<?> factory = Class.forName("net.minecraftforge.event.ForgeEventFactory");
                mh = MethodHandles.publicLookup().findStatic(
                        factory, "onExplosionDetonate",
                        MethodType.methodType(void.class, Level.class, Explosion.class, List.class, double.class));
                onExplosionDetonate = mh;
            }
            mh.invokeExact(level, explosion, entities, diameter);
        } catch (Throwable t) {
            if (t instanceof RuntimeException re) {
                throw re;
            }
            if (t instanceof Error err) {
                throw err;
            }
            throw new IllegalStateException("Failed to invoke ForgeEventFactory#onExplosionDetonate", t);
        }
    }
}
