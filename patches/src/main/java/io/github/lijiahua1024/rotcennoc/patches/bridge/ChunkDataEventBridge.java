package io.github.lijiahua1024.rotcennoc.patches.bridge;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.chunk.ChunkAccess;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

/**
 * Task 23 chunkmap group bridge: posts Forge's ChunkDataEvent.Save with the serialized
 * chunk tag so listeners can modify the NBT before it is written to disk.
 */
public final class ChunkDataEventBridge {
    private static volatile MethodHandle saveCtor;
    private static volatile Object eventBus;
    private static volatile MethodHandle post;

    private ChunkDataEventBridge() {
    }

    public static void postSave(ChunkAccess chunk, ServerLevel level, CompoundTag data) {
        try {
            if (saveCtor == null) {
                Class<?> saveCls = Class.forName("net.minecraftforge.event.level.ChunkDataEvent$Save");
                saveCtor = MethodHandles.publicLookup().findConstructor(
                        saveCls, MethodType.methodType(void.class, ChunkAccess.class,
                                net.minecraft.world.level.LevelAccessor.class, CompoundTag.class));
                Object bus = Class.forName("net.minecraftforge.common.MinecraftForge").getField("EVENT_BUS").get(null);
                Class<?> busCls = Class.forName("net.minecraftforge.eventbus.api.IEventBus");
                Class<?> baseEventCls = Class.forName("net.minecraftforge.eventbus.api.Event");
                eventBus = bus;
                post = MethodHandles.publicLookup().findVirtual(
                        busCls, "post", MethodType.methodType(boolean.class, baseEventCls));
            }
            Object event = saveCtor.invoke(chunk, level, data);
            post.invoke(eventBus, event);
        } catch (Throwable t) {
            if (t instanceof RuntimeException re) {
                throw re;
            }
            if (t instanceof Error err) {
                throw err;
            }
            throw new IllegalStateException("Failed to post ChunkDataEvent.Save", t);
        }
    }
}
