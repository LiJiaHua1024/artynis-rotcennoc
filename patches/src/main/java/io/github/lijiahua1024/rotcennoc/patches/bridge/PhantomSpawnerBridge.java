package io.github.lijiahua1024.rotcennoc.patches.bridge;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.RandomSource;
import net.minecraft.world.DifficultyInstance;
import net.minecraft.world.entity.player.Player;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;

/**
 * Task 23 phantom group bridge: posts Forge's PlayerSpawnPhantomsEvent once per
 * non-spectator player and keeps the difficulty / result / phantomsToSpawn for
 * the rest of PhantomSpawner#tick.
 */
public final class PhantomSpawnerBridge {
    private static final ThreadLocal<State> STATE = new ThreadLocal<>();
    private static volatile Constructor<?> eventCtor;
    private static volatile Object eventBus;
    private static volatile Method postMethod;
    private static volatile Method getResultMethod;
    private static volatile Method getPhantomsToSpawnMethod;
    private static volatile Object resultAllow;
    private static volatile Object resultDeny;

    private PhantomSpawnerBridge() {
    }

    private static final class State {
        final DifficultyInstance difficulty;
        final int result;
        final int phantomsToSpawn;

        State(DifficultyInstance difficulty, int result, int phantomsToSpawn) {
            this.difficulty = difficulty;
            this.result = result;
            this.phantomsToSpawn = phantomsToSpawn;
        }
    }

    public static void begin(ServerLevel level, ServerPlayer player, BlockPos pos, RandomSource random) {
        DifficultyInstance difficulty = level.getCurrentDifficultyAt(pos);
        int initial = 1 + random.nextInt(difficulty.getDifficulty().getId() + 1);
        try {
            if (eventCtor == null) {
                Class<?> eventCls = Class.forName("net.minecraftforge.event.entity.player.PlayerSpawnPhantomsEvent");
                Constructor<?> ctor = eventCls.getConstructor(Player.class, int.class);
                Object bus = Class.forName("net.minecraftforge.common.MinecraftForge").getField("EVENT_BUS").get(null);
                Class<?> busCls = Class.forName("net.minecraftforge.eventbus.api.IEventBus");
                Class<?> baseEventCls = Class.forName("net.minecraftforge.eventbus.api.Event");
                Method post = busCls.getMethod("post", baseEventCls);
                Method getResult = baseEventCls.getMethod("getResult");
                Method getPhantoms = eventCls.getMethod("getPhantomsToSpawn");
                Class<?> resultCls = Class.forName("net.minecraftforge.eventbus.api.Event$Result");
                Object allow = null;
                Object deny = null;
                for (Object constant : resultCls.getEnumConstants()) {
                    if ("ALLOW".equals(constant.toString())) {
                        allow = constant;
                    } else if ("DENY".equals(constant.toString())) {
                        deny = constant;
                    }
                }
                if (allow == null || deny == null) {
                    throw new IllegalStateException("Event.Result constants not found");
                }
                eventCtor = ctor;
                eventBus = bus;
                postMethod = post;
                getResultMethod = getResult;
                getPhantomsToSpawnMethod = getPhantoms;
                resultAllow = allow;
                resultDeny = deny;
            }
            Object event = eventCtor.newInstance(player, initial);
            postMethod.invoke(eventBus, event);
            Object result = getResultMethod.invoke(event);
            int code = 0;
            if (result == resultAllow) {
                code = 1;
            } else if (result == resultDeny) {
                code = 2;
            }
            int phantoms = (int) getPhantomsToSpawnMethod.invoke(event);
            STATE.set(new State(difficulty, code, phantoms));
        } catch (Throwable t) {
            Throwable cause = t.getCause() != null ? t.getCause() : t;
            if (cause instanceof RuntimeException re) {
                throw re;
            }
            if (cause instanceof Error err) {
                throw err;
            }
            throw new IllegalStateException("Failed to post PlayerSpawnPhantomsEvent", cause);
        }
    }

    public static boolean hasState() {
        return STATE.get() != null;
    }

    public static int result() {
        State state = STATE.get();
        return state == null ? 0 : state.result;
    }

    public static DifficultyInstance difficulty() {
        State state = STATE.get();
        return state == null ? null : state.difficulty;
    }

    public static int phantomsToSpawn() {
        State state = STATE.get();
        return state == null ? -1 : state.phantomsToSpawn;
    }

    public static void clear() {
        STATE.remove();
    }
}
