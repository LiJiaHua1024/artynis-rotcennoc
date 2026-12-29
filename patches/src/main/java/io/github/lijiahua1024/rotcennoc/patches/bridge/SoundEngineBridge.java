package io.github.lijiahua1024.rotcennoc.patches.bridge;

import com.mojang.blaze3d.audio.Channel;
import net.minecraft.client.resources.sounds.Sound;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.AudioStream;
import net.minecraft.client.sounds.SoundBufferLibrary;
import net.minecraft.client.sounds.SoundEngine;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * Client-only bridge for the SoundEngine#play conflict group. Uses cached MethodHandles and
 * avoids naming SoundEngine's private ChannelHandle type so the class can only be loaded on
 * the client.
 */
public final class SoundEngineBridge {
    private static volatile MethodHandle forgeHooksClientPlaySound;
    private static volatile MethodHandle soundInstanceGetStream;
    private static volatile MethodHandle eventBusPost;
    private static volatile Object eventBus;
    private static volatile MethodHandle soundSourceEventCtor;
    private static volatile MethodHandle streamingSourceEventCtor;
    private static volatile Field channelMapField;
    private static volatile MethodHandle channelExecute;
    private static volatile MethodHandle channelPlay;
    private static final ConcurrentHashMap<Class<?>, MethodHandle> CHANNEL_SETTERS = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<Class<?>, Boolean> CUSTOM_GET_STREAM = new ConcurrentHashMap<>();

    private SoundEngineBridge() {}

    private static RuntimeException unwrap(Throwable t) {
        if (t instanceof RuntimeException re) {
            return re;
        }
        if (t instanceof Error err) {
            throw err;
        }
        return new IllegalStateException("Sound engine bridge invocation failed", t);
    }

    public static SoundInstance playSound(SoundEngine engine, SoundInstance instance) {
        try {
            MethodHandle mh = forgeHooksClientPlaySound;
            if (mh == null) {
                Class<?> cls = Class.forName("net.minecraftforge.client.ForgeHooksClient");
                mh = MethodHandles.publicLookup().findStatic(
                        cls, "playSound",
                        MethodType.methodType(SoundInstance.class, SoundEngine.class, SoundInstance.class));
                forgeHooksClientPlaySound = mh;
            }
            return (SoundInstance) mh.invokeExact(engine, instance);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    public static boolean hasCustomGetStream(SoundInstance instance) {
        return CUSTOM_GET_STREAM.computeIfAbsent(instance.getClass(), cls -> {
            try {
                Method m = cls.getMethod("getStream", SoundBufferLibrary.class, Sound.class, boolean.class);
                return m.getDeclaringClass() != SoundInstance.class;
            } catch (NoSuchMethodException e) {
                return Boolean.FALSE;
            }
        });
    }

    @SuppressWarnings("unchecked")
    public static CompletableFuture<AudioStream> getStream(
            SoundInstance instance, SoundBufferLibrary buffers, Sound sound, boolean looping) {
        try {
            MethodHandle mh = soundInstanceGetStream;
            if (mh == null) {
                mh = MethodHandles.publicLookup().findVirtual(
                        SoundInstance.class, "getStream",
                        MethodType.methodType(CompletableFuture.class, SoundBufferLibrary.class, Sound.class, boolean.class));
                soundInstanceGetStream = mh;
            }
            return (CompletableFuture<AudioStream>) mh.invokeExact(instance, buffers, sound, looping);
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    public static void playAndPost(
            SoundEngine engine, SoundInstance instance, Consumer<?> lambda, Object stream, boolean streaming) {
        try {
            Object channelHandle = findChannelHandleFromLambda(lambda);
            if (channelHandle == null) {
                channelHandle = findChannelHandle(engine, instance);
            }
            if (channelHandle == null) {
                StringBuilder sb = new StringBuilder();
                for (Field f : lambda.getClass().getDeclaredFields()) {
                    f.setAccessible(true);
                    sb.append(f.getName()).append('=').append(f.get(lambda)).append(' ');
                }
                String message = "[SoundEngineBridge] missing ChannelHandle streaming=" + streaming
                        + " lambda=" + lambda.getClass().getName() + " fields=[" + sb + "] engine=" + engine;
                System.err.println(message);
                throw new IllegalStateException(message);
            }
            MethodHandle execute = channelExecute;
            if (execute == null) {
                Method method = findExecuteMethod(channelHandle.getClass());
                method.setAccessible(true);
                execute = MethodHandles.lookup().unreflect(method)
                        .asType(MethodType.methodType(void.class, Object.class, Consumer.class));
                channelExecute = execute;
            }
            Consumer task = channel -> {
                try {
                    applyStream((Channel) channel, stream);
                    playChannel((Channel) channel);
                    postEvent(engine, instance, (Channel) channel, streaming);
                } catch (Throwable t) {
                    System.err.println("[SoundEngineBridge] channel task failed streaming=" + streaming);
                    t.printStackTrace();
                    throw unwrap(t);
                }
            };
            execute.invokeExact(channelHandle, task);
        } catch (Throwable t) {
            System.err.println("[SoundEngineBridge] playAndPost failed streaming=" + streaming);
            t.printStackTrace();
            throw unwrap(t);
        }
    }

    private static Method findExecuteMethod(Class<?> channelHandleClass) {
        for (Method m : channelHandleClass.getDeclaredMethods()) {
            if (m.getParameterCount() == 1
                    && m.getParameterTypes()[0] == Consumer.class
                    && m.getReturnType() == void.class) {
                return m;
            }
        }
        throw new IllegalStateException("No ChannelHandle.execute(Consumer) on " + channelHandleClass);
    }

    private static void applyStream(Channel channel, Object stream) throws Throwable {
        MethodHandle setter = CHANNEL_SETTERS.computeIfAbsent(stream.getClass(), cls -> {
            for (Method m : Channel.class.getDeclaredMethods()) {
                if (m.getParameterCount() == 1
                        && m.getReturnType() == void.class
                        && !m.getParameterTypes()[0].isPrimitive()
                        && m.getParameterTypes()[0].isAssignableFrom(cls)) {
                    try {
                        m.setAccessible(true);
                        return MethodHandles.lookup().unreflect(m)
                                .asType(MethodType.methodType(void.class, Channel.class, Object.class));
                    } catch (IllegalAccessException e) {
                        throw new IllegalStateException(e);
                    }
                }
            }
            throw new IllegalStateException("No Channel setter for " + cls);
        });
        setter.invokeExact(channel, stream);
    }

    private static void playChannel(Channel channel) throws Throwable {
        MethodHandle play = channelPlay;
        if (play == null) {
            Method m;
            try {
                m = Channel.class.getDeclaredMethod("play");
                m.setAccessible(true);
            } catch (NoSuchMethodException e) {
                throw new IllegalStateException("No Channel.play()", e);
            }
            play = MethodHandles.lookup().unreflect(m)
                    .asType(MethodType.methodType(void.class, Channel.class));
            channelPlay = play;
        }
        play.invokeExact(channel);
    }

    private static Object findChannelHandleFromLambda(Consumer<?> lambda) throws IllegalAccessException {
        for (Field f : lambda.getClass().getDeclaredFields()) {
            f.setAccessible(true);
            Object value = f.get(lambda);
            if (value == null) {
                continue;
            }
            for (Method m : value.getClass().getDeclaredMethods()) {
                if (m.getParameterCount() == 1
                        && m.getParameterTypes()[0] == Consumer.class
                        && m.getReturnType() == void.class) {
                    return value;
                }
            }
        }
        return null;
    }

    private static Object findChannelHandle(SoundEngine engine, SoundInstance instance) throws IllegalAccessException {
        Field field = channelMapField;
        if (field != null) {
            Map<?, ?> map = (Map<?, ?>) field.get(engine);
            return map == null ? null : map.get(instance);
        }
        for (Field f : SoundEngine.class.getDeclaredFields()) {
            if (!Map.class.isAssignableFrom(f.getType())) {
                continue;
            }
            f.setAccessible(true);
            Map<?, ?> map = (Map<?, ?>) f.get(engine);
            if (map == null) {
                continue;
            }
            Object value = map.get(instance);
            if (value != null) {
                for (Method m : value.getClass().getDeclaredMethods()) {
                    if (m.getParameterCount() == 1 && m.getParameterTypes()[0] == Consumer.class) {
                        channelMapField = f;
                        return value;
                    }
                }
            }
        }
        return null;
    }

    private static void postEvent(SoundEngine engine, SoundInstance instance, Channel channel, boolean streaming) {
        try {
            MethodHandle ctor = streaming ? streamingSourceEventCtor : soundSourceEventCtor;
            if (ctor == null) {
                Class<?> evtCls = Class.forName(streaming
                        ? "net.minecraftforge.client.event.sound.PlayStreamingSourceEvent"
                        : "net.minecraftforge.client.event.sound.PlaySoundSourceEvent");
                ctor = MethodHandles.publicLookup().findConstructor(
                                evtCls,
                                MethodType.methodType(void.class, SoundEngine.class, SoundInstance.class, Channel.class))
                        .asType(MethodType.methodType(Object.class, SoundEngine.class, SoundInstance.class, Channel.class));
                if (streaming) {
                    streamingSourceEventCtor = ctor;
                } else {
                    soundSourceEventCtor = ctor;
                }
            }
            Object event = ctor.invokeExact(engine, instance, channel);
            MethodHandle post = eventBusPost;
            if (post == null) {
                Class<?> busCls = Class.forName("net.minecraftforge.eventbus.api.IEventBus");
                Class<?> eventBaseCls = Class.forName("net.minecraftforge.eventbus.api.Event");
                Class<?> mfCls = Class.forName("net.minecraftforge.common.MinecraftForge");
                Object bus = mfCls.getField("EVENT_BUS").get(null);
                post = MethodHandles.publicLookup().findVirtual(
                                busCls, "post", MethodType.methodType(boolean.class, eventBaseCls))
                        .asType(MethodType.methodType(boolean.class, Object.class, Object.class));
                eventBus = bus;
                eventBusPost = post;
            }
            boolean ignored = (boolean) post.invokeExact(eventBus, event);
        } catch (InvocationTargetException ite) {
            throw unwrap(ite.getCause());
        } catch (Throwable t) {
            throw unwrap(t);
        }
    }
}
