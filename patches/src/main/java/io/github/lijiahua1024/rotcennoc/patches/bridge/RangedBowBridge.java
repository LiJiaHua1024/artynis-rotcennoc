package io.github.lijiahua1024.rotcennoc.patches.bridge;

import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.item.BowItem;
import net.minecraft.world.item.Item;

import java.lang.reflect.Method;
import java.util.function.Predicate;

/**
 * Task 23 rangedbow group bridge: invokes Forge's ProjectileUtil.getWeaponHoldingHand
 * (LivingEntity, Predicate&lt;Item&gt;) overload.
 */
public final class RangedBowBridge {
    private static volatile Method getWeaponHoldingHand;

    private RangedBowBridge() {
    }

    public static InteractionHand getWeaponHoldingHand(LivingEntity living) {
        try {
            Method m = getWeaponHoldingHand;
            if (m == null) {
                Class<?> cls = ProjectileUtil.class;
                m = cls.getMethod("getWeaponHoldingHand", LivingEntity.class, Predicate.class);
                getWeaponHoldingHand = m;
            }
            Predicate<Item> predicate = item -> item instanceof BowItem;
            return (InteractionHand) m.invoke(null, living, predicate);
        } catch (Throwable t) {
            if (t instanceof RuntimeException re) {
                throw re;
            }
            if (t instanceof Error err) {
                throw err;
            }
            Throwable cause = t.getCause() != null ? t.getCause() : t;
            if (cause instanceof RuntimeException re) {
                throw re;
            }
            if (cause instanceof Error err) {
                throw err;
            }
            throw new IllegalStateException("Failed to invoke ProjectileUtil#getWeaponHoldingHand", cause);
        }
    }
}
