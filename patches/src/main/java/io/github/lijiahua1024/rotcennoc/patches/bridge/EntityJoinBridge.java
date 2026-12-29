package io.github.lijiahua1024.rotcennoc.patches.bridge;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

/**
 * Task 23 persistent_entity group bridge: posts Forge's
 * {@code EntityJoinLevelEvent(Entity, Level, boolean)} on the Forge event bus and returns
 * whether it was canceled.
 */
public final class EntityJoinBridge {
    private static volatile MethodHandle eventCtor;
    private static volatile Object eventBus;
    private static volatile MethodHandle post;

    private EntityJoinBridge() {
    }

    public static boolean postEntityJoinLevel(Entity entity, Level level, boolean loadedFromDisk) {
        try {
            if (eventCtor == null) {
                Class<?> eventCls = Class.forName("net.minecraftforge.event.entity.EntityJoinLevelEvent");
                eventCtor = MethodHandles.publicLookup().findConstructor(
                        eventCls, MethodType.methodType(void.class, Entity.class, Level.class, boolean.class));
                Class<?> forgeCls = Class.forName("net.minecraftforge.common.MinecraftForge");
                eventBus = forgeCls.getField("EVENT_BUS").get(null);
                Class<?> busCls = Class.forName("net.minecraftforge.eventbus.api.IEventBus");
                Class<?> baseEventCls = Class.forName("net.minecraftforge.eventbus.api.Event");
                post = MethodHandles.publicLookup().findVirtual(
                        busCls, "post", MethodType.methodType(boolean.class, baseEventCls));
            }
            Object event = eventCtor.invoke(entity, level, loadedFromDisk);
            return (boolean) post.invoke(eventBus, event);
        } catch (Throwable t) {
            if (t instanceof RuntimeException re) {
                throw re;
            }
            if (t instanceof Error err) {
                throw err;
            }
            throw new IllegalStateException("Failed to post EntityJoinLevelEvent", t);
        }
    }
}
