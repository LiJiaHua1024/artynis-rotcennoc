package io.github.lijiahua1024.rotcennoc.patches.bridge;

import net.minecraft.world.entity.AgeableMob;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.animal.Animal;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

/**
 * Task 23 animal group bridge: posts Forge's {@code BabyEntitySpawnEvent} on the Forge event
 * bus and returns {@code event.getChild()}; {@code canceled[0]} receives the post result.
 */
public final class BreedingBridge {
    private static volatile MethodHandle eventCtor;
    private static volatile Object eventBus;
    private static volatile MethodHandle post;
    private static volatile MethodHandle getChild;

    private BreedingBridge() {
    }

    public static AgeableMob postBabyEntitySpawn(Animal parent, Animal partner, AgeableMob proposed, boolean[] canceled) {
        try {
            if (eventCtor == null) {
                Class<?> eventCls = Class.forName("net.minecraftforge.event.entity.living.BabyEntitySpawnEvent");
                eventCtor = MethodHandles.publicLookup().findConstructor(
                        eventCls, MethodType.methodType(void.class, Mob.class, Mob.class, AgeableMob.class));
                Class<?> forgeCls = Class.forName("net.minecraftforge.common.MinecraftForge");
                eventBus = forgeCls.getField("EVENT_BUS").get(null);
                Class<?> busCls = Class.forName("net.minecraftforge.eventbus.api.IEventBus");
                Class<?> baseEventCls = Class.forName("net.minecraftforge.eventbus.api.Event");
                post = MethodHandles.publicLookup().findVirtual(
                        busCls, "post", MethodType.methodType(boolean.class, baseEventCls));
                getChild = MethodHandles.publicLookup().findVirtual(
                        eventCls, "getChild", MethodType.methodType(AgeableMob.class));
            }
            Object event = eventCtor.invoke(parent, partner, proposed);
            canceled[0] = (boolean) post.invoke(eventBus, event);
            return (AgeableMob) getChild.invoke(event);
        } catch (Throwable t) {
            if (t instanceof RuntimeException re) {
                throw re;
            }
            if (t instanceof Error err) {
                throw err;
            }
            throw new IllegalStateException("Failed to post BabyEntitySpawnEvent", t);
        }
    }
}
