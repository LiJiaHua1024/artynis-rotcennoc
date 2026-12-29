package io.github.lijiahua1024.rotcennoc.patches.bridge;

import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.item.ItemEntity;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.Collection;

/**
 * Task 23 die group bridge: invokes Forge's getLootingLevel, captureDrops and onLivingDrops hooks.
 */
public final class LivingDropsBridge {
    private static volatile MethodHandle getLootingLevel;
    private static volatile MethodHandle captureDrops;
    private static volatile MethodHandle onLivingDrops;

    private LivingDropsBridge() {
    }

    public static int getLootingLevel(LivingEntity target, Entity killer, DamageSource cause) {
        try {
            MethodHandle mh = getLootingLevel;
            if (mh == null) {
                Class<?> hooks = Class.forName("net.minecraftforge.common.ForgeHooks");
                mh = MethodHandles.publicLookup().findStatic(
                        hooks, "getLootingLevel",
                        MethodType.methodType(int.class, Entity.class, Entity.class, DamageSource.class));
                getLootingLevel = mh;
            }
            return (int) mh.invokeExact((Entity) target, killer, cause);
        } catch (Throwable t) {
            throw fail(t, "Failed to invoke ForgeHooks#getLootingLevel");
        }
    }

    public static Collection<ItemEntity> captureDrops(LivingEntity entity, Collection<ItemEntity> drops) {
        try {
            MethodHandle mh = captureDrops;
            if (mh == null) {
                mh = MethodHandles.publicLookup().findVirtual(
                        LivingEntity.class, "captureDrops",
                        MethodType.methodType(Collection.class, Collection.class));
                captureDrops = mh;
            }
            return (Collection<ItemEntity>) mh.invokeExact(entity, drops);
        } catch (Throwable t) {
            throw fail(t, "Failed to invoke Entity#captureDrops");
        }
    }

    public static boolean onLivingDrops(LivingEntity entity, DamageSource source, Collection<ItemEntity> drops,
                                        int lootingLevel, boolean recentlyHit) {
        try {
            MethodHandle mh = onLivingDrops;
            if (mh == null) {
                Class<?> hooks = Class.forName("net.minecraftforge.common.ForgeHooks");
                mh = MethodHandles.publicLookup().findStatic(
                        hooks, "onLivingDrops",
                        MethodType.methodType(boolean.class, LivingEntity.class, DamageSource.class, Collection.class, int.class, boolean.class));
                onLivingDrops = mh;
            }
            return (boolean) mh.invokeExact(entity, source, drops, lootingLevel, recentlyHit);
        } catch (Throwable t) {
            throw fail(t, "Failed to invoke ForgeHooks#onLivingDrops");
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
