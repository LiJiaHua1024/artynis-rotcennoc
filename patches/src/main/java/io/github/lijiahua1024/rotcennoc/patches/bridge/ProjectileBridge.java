package io.github.lijiahua1024.rotcennoc.patches.bridge;

import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.phys.HitResult;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

/**
 * Task 23 projectile group bridge: invokes Forge's
 * {@code ForgeEventFactory#onProjectileImpact(Projectile, HitResult)} without compile-time
 * Forge API references.
 */
public final class ProjectileBridge {
    private static volatile MethodHandle onProjectileImpact;

    private ProjectileBridge() {
    }

    public static boolean onProjectileImpact(Projectile projectile, HitResult hitResult) {
        try {
            MethodHandle mh = onProjectileImpact;
            if (mh == null) {
                Class<?> factory = Class.forName("net.minecraftforge.event.ForgeEventFactory");
                mh = MethodHandles.publicLookup().findStatic(
                        factory, "onProjectileImpact",
                        MethodType.methodType(boolean.class, Projectile.class, HitResult.class));
                onProjectileImpact = mh;
            }
            return (boolean) mh.invokeExact(projectile, hitResult);
        } catch (Throwable t) {
            if (t instanceof RuntimeException re) {
                throw re;
            }
            if (t instanceof Error err) {
                throw err;
            }
            throw new IllegalStateException("Failed to invoke ForgeEventFactory#onProjectileImpact", t);
        }
    }
}
