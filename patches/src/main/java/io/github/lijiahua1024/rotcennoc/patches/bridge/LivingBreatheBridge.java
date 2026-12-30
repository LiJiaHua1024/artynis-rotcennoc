package io.github.lijiahua1024.rotcennoc.patches.bridge;

import net.minecraft.core.BlockPos;
import net.minecraft.world.effect.MobEffectUtil;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.Blocks;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.function.BiPredicate;

/**
 * Task 23 breathe group bridge: replicates ForgeHooks#onLivingBreathe event firing and air
 * supply rules while the vanilla LivingEntity.baseTick bytecode (and debugify's addParticle
 * @ModifyArg anchor) stays in place.
 */
public final class LivingBreatheBridge {
    private static final ThreadLocal<State> STATE = new ThreadLocal<>();

    private static volatile Constructor<?> breatheCtor;
    private static volatile Constructor<?> drownCtor;
    private static volatile Object eventBus;
    private static volatile Method postMethod;
    private static volatile Method isCanceledMethod;
    private static volatile Method canBreatheMethod;
    private static volatile Method canRefillMethod;
    private static volatile Method getConsumeMethod;
    private static volatile Method getRefillMethod;
    private static volatile Method isDrowningMethod;
    private static volatile Method getDamageMethod;
    private static volatile Method getBubbleCountMethod;
    private static volatile Class<?> fluidTypeClass;
    private static volatile Method getEyeFluidTypeMethod;
    private static volatile Method canDrownMethod;
    private static volatile Method isFluidAirMethod;
    private static volatile Method canBeRiddenMethod;
    private static volatile Method isInFluidTypeMethod;
    private static volatile Method canFluidExtinguishMethod;

    private LivingBreatheBridge() {
    }

    private static final class State {
        final LivingEntity entity;
        boolean shouldEnter;
        int bubbleCount;
        float damage;
        int forwarded;

        State(LivingEntity entity) {
            this.entity = entity;
        }
    }

    private static void ensureReflection() throws Exception {
        if (breatheCtor != null) {
            return;
        }
        Class<?> breatheCls = Class.forName("net.minecraftforge.event.entity.living.LivingBreatheEvent");
        Class<?> drownCls = Class.forName("net.minecraftforge.event.entity.living.LivingDrownEvent");
        Class<?> baseEventCls = Class.forName("net.minecraftforge.eventbus.api.Event");
        Class<?> busCls = Class.forName("net.minecraftforge.eventbus.api.IEventBus");
        fluidTypeClass = Class.forName("net.minecraftforge.fluids.FluidType");
        Constructor<?> bCtor = breatheCls.getConstructor(LivingEntity.class, boolean.class, int.class, int.class, boolean.class);
        Constructor<?> dCtor = drownCls.getConstructor(LivingEntity.class, boolean.class, float.class, int.class);
        Object bus = Class.forName("net.minecraftforge.common.MinecraftForge").getField("EVENT_BUS").get(null);
        Method post = busCls.getMethod("post", baseEventCls);
        Method canceled = baseEventCls.getMethod("isCanceled");
        Method canBreathe = breatheCls.getMethod("canBreathe");
        Method canRefill = breatheCls.getMethod("canRefillAir");
        Method getConsume = breatheCls.getMethod("getConsumeAirAmount");
        Method getRefill = breatheCls.getMethod("getRefillAirAmount");
        Method isDrowning = drownCls.getMethod("isDrowning");
        Method getDamage = drownCls.getMethod("getDamageAmount");
        Method getBubbles = drownCls.getMethod("getBubbleCount");
        Method getEye = Entity.class.getMethod("getEyeInFluidType");
        Method canDrown = LivingEntity.class.getMethod("canDrownInFluidType", fluidTypeClass);
        Method isAir = fluidTypeClass.getMethod("isAir");
        Method canBeRidden = Entity.class.getMethod("canBeRiddenUnderFluidType", fluidTypeClass, Entity.class);
        Method isIn = Entity.class.getMethod("isInFluidType", BiPredicate.class);
        Method canExt = Entity.class.getMethod("canFluidExtinguish", fluidTypeClass);
        breatheCtor = bCtor;
        drownCtor = dCtor;
        eventBus = bus;
        postMethod = post;
        isCanceledMethod = canceled;
        canBreatheMethod = canBreathe;
        canRefillMethod = canRefill;
        getConsumeMethod = getConsume;
        getRefillMethod = getRefill;
        isDrowningMethod = isDrowning;
        getDamageMethod = getDamage;
        getBubbleCountMethod = getBubbles;
        getEyeFluidTypeMethod = getEye;
        canDrownMethod = canDrown;
        isFluidAirMethod = isAir;
        canBeRiddenMethod = canBeRidden;
        isInFluidTypeMethod = isIn;
        canFluidExtinguishMethod = canExt;
    }

    public static void onLivingBreathe(LivingEntity entity, int consumeAirAmount, int refillAirAmount) {
        try {
            ensureReflection();
            Object eyeType = getEyeFluidTypeMethod.invoke(entity);
            boolean isAir = (boolean) isFluidAirMethod.invoke(eyeType)
                    || entity.level().getBlockState(BlockPos.containing(entity.getX(), entity.getEyeY(), entity.getZ())).is(Blocks.BUBBLE_COLUMN);
            boolean canBreathe = !(boolean) canDrownMethod.invoke(entity, eyeType)
                    || MobEffectUtil.hasWaterBreathing(entity)
                    || (entity instanceof Player player && player.getAbilities().invulnerable);
            Object breatheEvent = breatheCtor.newInstance(entity, isAir || canBreathe, consumeAirAmount, refillAirAmount, isAir);
            postMethod.invoke(eventBus, breatheEvent);
            boolean eventCanBreathe = (boolean) canBreatheMethod.invoke(breatheEvent);
            boolean eventCanRefill = (boolean) canRefillMethod.invoke(breatheEvent);
            int consume = (int) getConsumeMethod.invoke(breatheEvent);
            int refill = (int) getRefillMethod.invoke(breatheEvent);
            if (eventCanBreathe) {
                if (eventCanRefill) {
                    entity.setAirSupply(Math.min(entity.getAirSupply() + refill, entity.getMaxAirSupply()));
                }
            } else {
                entity.setAirSupply(entity.getAirSupply() - consume);
            }
            State state = new State(entity);
            if (entity.getAirSupply() <= 0) {
                Object drownEvent = drownCtor.newInstance(entity, entity.getAirSupply() <= -20, 2.0F, 8);
                postMethod.invoke(eventBus, drownEvent);
                boolean canceled = (boolean) isCanceledMethod.invoke(drownEvent);
                boolean drowning = (boolean) isDrowningMethod.invoke(drownEvent);
                if (!canceled && drowning) {
                    entity.setAirSupply(0);
                    state.shouldEnter = true;
                    state.bubbleCount = (int) getBubbleCountMethod.invoke(drownEvent);
                    state.damage = (float) getDamageMethod.invoke(drownEvent);
                }
            }
            STATE.set(state);
            if (!isAir && !entity.level().isClientSide && entity.isPassenger() && entity.getVehicle() != null
                    && !(boolean) canBeRiddenMethod.invoke(entity.getVehicle(), eyeType, entity)) {
                entity.stopRiding();
            }
        } catch (Throwable t) {
            throw unwrap("Failed to run ForgeHooks#onLivingBreathe equivalent", t);
        }
    }

    public static boolean shouldEnterDrownBlock(LivingEntity entity) {
        State state = STATE.get();
        return state != null && state.entity == entity && state.shouldEnter;
    }

    public static boolean allowBubbleParticle() {
        State state = STATE.get();
        if (state == null || !state.shouldEnter) {
            return false;
        }
        state.forwarded++;
        return state.forwarded <= state.bubbleCount;
    }

    public static float consumeDrownDamage(LivingEntity entity) {
        State state = STATE.get();
        if (state == null || state.entity != entity || !state.shouldEnter) {
            return 0.0F;
        }
        return state.damage;
    }

    public static boolean canFluidExtinguish(LivingEntity entity) {
        try {
            ensureReflection();
            BiPredicate<Object, Object> predicate = (type, height) -> {
                try {
                    return (boolean) canFluidExtinguishMethod.invoke(entity, type);
                } catch (ReflectiveOperationException e) {
                    throw new IllegalStateException("Failed to invoke Entity#canFluidExtinguish", e);
                }
            };
            return (boolean) isInFluidTypeMethod.invoke(entity, predicate);
        } catch (Throwable t) {
            throw unwrap("Failed to evaluate Forge canFluidExtinguish predicate", t);
        }
    }

    private static RuntimeException unwrap(String message, Throwable t) {
        if (t instanceof RuntimeException re) {
            return re;
        }
        if (t instanceof Error err) {
            throw err;
        }
        Throwable cause = t.getCause() != null ? t.getCause() : t;
        if (cause instanceof RuntimeException re) {
            return re;
        }
        if (cause instanceof Error err) {
            throw err;
        }
        return new IllegalStateException(message, cause);
    }
}
