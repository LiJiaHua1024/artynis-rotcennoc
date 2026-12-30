package io.github.lijiahua1024.rotcennoc.patches.bridge;

import net.minecraft.world.level.block.entity.ChestBlockEntity;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

/**
 * Task 23 chest group bridge: applies Forge's chestHandler invalidation on
 * ChestBlockEntity.setBlockState while the method itself stays out of the target class
 * so lithium's @Intrinsic override still applies.
 */
public final class ChestBlockEntityBridge {
    private static volatile Field chestHandlerField;
    private static volatile Method invalidateMethod;

    private ChestBlockEntityBridge() {
    }

    public static void onSetBlockState(Object chest) {
        try {
            Field field = chestHandlerField;
            if (field == null) {
                field = ChestBlockEntity.class.getDeclaredField("chestHandler");
                field.setAccessible(true);
                chestHandlerField = field;
            }
            Object handler = field.get(chest);
            if (handler != null) {
                field.set(chest, null);
                Method invalidate = invalidateMethod;
                if (invalidate == null) {
                    invalidate = handler.getClass().getMethod("invalidate");
                    invalidateMethod = invalidate;
                }
                invalidate.invoke(handler);
            }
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
            throw new IllegalStateException("Failed to invalidate ChestBlockEntity chestHandler", cause);
        }
    }
}
