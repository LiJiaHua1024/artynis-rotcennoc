package io.github.lijiahua1024.rotcennoc.patches.bridge;

import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;

/**
 * Task 23 living2 group bridge: posts Forge's MobEffectEvent.Added through the Forge event bus.
 */
public final class MobEffectBridge {
    private static volatile Constructor<?> addedCtor;
    private static volatile Object eventBus;
    private static volatile Method postMethod;

    private MobEffectBridge() {
    }

    public static void postAdded(LivingEntity entity, MobEffectInstance oldEffect, MobEffectInstance newEffect, Entity source) {
        try {
            if (addedCtor == null) {
                Class<?> added = Class.forName("net.minecraftforge.event.entity.living.MobEffectEvent$Added");
                Class<?> eventClass = Class.forName("net.minecraftforge.eventbus.api.Event");
                Class<?> forge = Class.forName("net.minecraftforge.common.MinecraftForge");
                Constructor<?> ctor = added.getConstructor(LivingEntity.class, MobEffectInstance.class, MobEffectInstance.class, Entity.class);
                Object bus = forge.getField("EVENT_BUS").get(null);
                Method post = Class.forName("net.minecraftforge.eventbus.api.IEventBus").getMethod("post", eventClass);
                addedCtor = ctor;
                eventBus = bus;
                postMethod = post;
            }
            Object event = addedCtor.newInstance(entity, oldEffect, newEffect, source);
            postMethod.invoke(eventBus, event);
        } catch (Throwable t) {
            Throwable cause = t.getCause() != null ? t.getCause() : t;
            if (cause instanceof RuntimeException re) {
                throw re;
            }
            if (cause instanceof Error err) {
                throw err;
            }
            throw new IllegalStateException("Failed to post MobEffectEvent.Added", cause);
        }
    }
}
