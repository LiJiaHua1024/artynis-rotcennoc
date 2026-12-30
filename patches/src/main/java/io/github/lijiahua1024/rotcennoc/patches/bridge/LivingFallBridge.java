package io.github.lijiahua1024.rotcennoc.patches.bridge;

import net.minecraft.world.entity.LivingEntity;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

/**
 * Task 23 living2 group bridge: invokes Forge's
 * {@code ForgeHooks#onLivingFall(LivingEntity, float, float)}.
 */
public final class LivingFallBridge {
    private static volatile MethodHandle onLivingFall;

    private LivingFallBridge() {
    }

    public static float[] onLivingFall(LivingEntity entity, float distance, float damageMultiplier) {
        try {
            MethodHandle mh = onLivingFall;
            if (mh == null) {
                Class<?> hooks = Class.forName("net.minecraftforge.common.ForgeHooks");
                mh = MethodHandles.publicLookup().findStatic(
                        hooks, "onLivingFall",
                        MethodType.methodType(float[].class, LivingEntity.class, float.class, float.class));
                onLivingFall = mh;
            }
            return (float[]) mh.invokeExact(entity, distance, damageMultiplier);
        } catch (Throwable t) {
            if (t instanceof RuntimeException re) {
                throw re;
            }
            if (t instanceof Error err) {
                throw err;
            }
            throw new IllegalStateException("Failed to invoke ForgeHooks#onLivingFall", t);
        }
    }
}
