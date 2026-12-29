package io.github.lijiahua1024.rotcennoc.patches.bridge;

import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

/**
 * Task 23 misc2 group bridge: invokes Forge's
 * {@code ForgeHooks#getProjectile(LivingEntity, ItemStack, ItemStack)}.
 */
public final class ProjectileHookBridge {
    private static volatile MethodHandle getProjectile;

    private ProjectileHookBridge() {
    }

    public static ItemStack getProjectile(LivingEntity entity, ItemStack weapon, ItemStack projectile) {
        try {
            MethodHandle mh = getProjectile;
            if (mh == null) {
                Class<?> hooks = Class.forName("net.minecraftforge.common.ForgeHooks");
                mh = MethodHandles.publicLookup().findStatic(
                        hooks, "getProjectile",
                        MethodType.methodType(ItemStack.class, LivingEntity.class, ItemStack.class, ItemStack.class));
                getProjectile = mh;
            }
            return (ItemStack) mh.invokeExact(entity, weapon, projectile);
        } catch (Throwable t) {
            if (t instanceof RuntimeException re) {
                throw re;
            }
            if (t instanceof Error err) {
                throw err;
            }
            throw new IllegalStateException("Failed to invoke ForgeHooks#getProjectile", t);
        }
    }
}
