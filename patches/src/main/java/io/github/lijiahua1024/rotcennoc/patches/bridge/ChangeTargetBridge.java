package io.github.lijiahua1024.rotcennoc.patches.bridge;

import net.minecraft.world.entity.LivingEntity;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

/**
 * Task 23 startattack group bridge: invokes ForgeHooks#onLivingChangeTarget with the
 * BEHAVIOR_TARGET type and returns the cancellation flag and new target.
 */
public final class ChangeTargetBridge {
    private static volatile MethodHandle onLivingChangeTarget;
    private static volatile MethodHandle isCanceled;
    private static volatile MethodHandle getNewTarget;

    private ChangeTargetBridge() {
    }

    public record Result(boolean canceled, LivingEntity newTarget) {
    }

    public static Result onLivingChangeTarget(LivingEntity entity, LivingEntity originalTarget, boolean behaviorTarget) {
        try {
            if (onLivingChangeTarget == null) {
                Class<?> hooks = Class.forName("net.minecraftforge.common.ForgeHooks");
                Class<?> eventCls = Class.forName("net.minecraftforge.event.entity.living.LivingChangeTargetEvent");
                Class<?> typeCls = Class.forName("net.minecraftforge.event.entity.living.LivingChangeTargetEvent$LivingTargetType");
                Class<?> typeIface = Class.forName("net.minecraftforge.event.entity.living.LivingChangeTargetEvent$ILivingTargetType");
                Class<?> typeIface = Class.forName("net.minecraftforge.event.entity.living.LivingChangeTargetEvent$ILivingTargetType");
                Object behavior = null;
                for (Object constant : typeCls.getEnumConstants()) {
                    if ("BEHAVIOR_TARGET".equals(constant.toString())) {
                        behavior = constant;
                        break;
                    }
                }
                if (behavior == null) {
                    throw new IllegalStateException("BEHAVIOR_TARGET constant not found");
                }
                MethodHandle hook = MethodHandles.publicLookup().findStatic(
                        hooks, "onLivingChangeTarget",
                        MethodType.methodType(eventCls, LivingEntity.class, LivingEntity.class, typeIface));
                Class<?> baseEventCls = Class.forName("net.minecraftforge.eventbus.api.Event");
                MethodHandle canceled = MethodHandles.publicLookup().findVirtual(
                        baseEventCls, "isCanceled", MethodType.methodType(boolean.class));
                MethodHandle newTarget = MethodHandles.publicLookup().findVirtual(
                        eventCls, "getNewTarget", MethodType.methodType(LivingEntity.class));
                behaviorTargetConstant = behavior;
                onLivingChangeTarget = hook;
                isCanceled = canceled;
                getNewTarget = newTarget;
            }
            Object event = onLivingChangeTarget.invoke(entity, originalTarget, behaviorTargetConstant);
            boolean canceled = (boolean) isCanceled.invoke(event);
            LivingEntity target = (LivingEntity) getNewTarget.invoke(event);
            return new Result(canceled, target);
        } catch (Throwable t) {
            if (t instanceof RuntimeException re) {
                throw re;
            }
            if (t instanceof Error err) {
                throw err;
            }
            throw new IllegalStateException("Failed to invoke ForgeHooks#onLivingChangeTarget", t);
        }
    }

    private static volatile Object behaviorTargetConstant;
}
