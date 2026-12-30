package io.github.lijiahua1024.rotcennoc.patches.bridge;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.DifficultyInstance;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.entity.SpawnGroupData;
import net.minecraft.world.level.BaseSpawner;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.ServerLevelAccessor;
import net.minecraft.world.level.SpawnData;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.function.BooleanSupplier;

/**
 * Task 23 basespawner group bridge: fires Forge's MobSpawnEvent.PositionCheck and
 * FinalizeSpawn (spawner overload) events via reflection without compiling against Forge.
 */
public final class BaseSpawnerBridge {
    private static final ThreadLocal<Boolean> OBSTRUCTION_RESULT = new ThreadLocal<>();
    private static final ThreadLocal<CheckContext> CONTEXT = new ThreadLocal<>();
    private static final ThreadLocal<FinalizeState> FINALIZE = new ThreadLocal<>();

    private static volatile Constructor<?> positionCheckCtor;
    private static volatile Object eventBus;
    private static volatile Method postMethod;
    private static volatile Method getResultMethod;
    private static volatile Method onFinalizeSpawnSpawner;
    private static volatile Method getDifficulty;
    private static volatile Method getSpawnType;
    private static volatile Method getSpawnData;
    private static volatile Method getSpawnTag;

    private BaseSpawnerBridge() {
    }

    private static final class CheckContext {
        final Mob mob;
        final ServerLevelAccessor level;
        final SpawnData spawnData;
        final BaseSpawner spawner;

        CheckContext(Mob mob, ServerLevelAccessor level, SpawnData spawnData, BaseSpawner spawner) {
            this.mob = mob;
            this.level = level;
            this.spawnData = spawnData;
            this.spawner = spawner;
        }
    }

    private static final class FinalizeState {
        final boolean fired;
        final Object event;

        FinalizeState(boolean fired, Object event) {
            this.fired = fired;
            this.event = event;
        }
    }

    public static boolean checkSpawnPosition(Mob mob, LevelAccessor level, MobSpawnType type, SpawnData spawnData,
                                             BaseSpawner spawner, BooleanSupplier vanillaCheck) {
        try {
            if (positionCheckCtor == null) {
                Class<?> pc = Class.forName("net.minecraftforge.event.entity.living.MobSpawnEvent$PositionCheck");
                positionCheckCtor = pc.getConstructor(Mob.class, ServerLevelAccessor.class, MobSpawnType.class, BaseSpawner.class);
                Class<?> busCls = Class.forName("net.minecraftforge.eventbus.api.IEventBus");
                Class<?> eventCls = Class.forName("net.minecraftforge.eventbus.api.Event");
                postMethod = busCls.getMethod("post", eventCls);
                eventBus = Class.forName("net.minecraftforge.common.MinecraftForge").getField("EVENT_BUS").get(null);
                getResultMethod = eventCls.getMethod("getResult");
            }
            Object event = positionCheckCtor.newInstance(mob, (ServerLevelAccessor) level, type, null);
            postMethod.invoke(eventBus, event);
            Object result = getResultMethod.invoke(event);
            String name = String.valueOf(result);
            boolean ok;
            if ("ALLOW".equals(name)) {
                ok = true;
            } else if ("DENY".equals(name)) {
                ok = false;
            } else {
                ok = (spawnData.getCustomSpawnRules().isPresent() || vanillaCheck.getAsBoolean())
                        && mob.checkSpawnObstruction((LevelReader) level);
            }
            OBSTRUCTION_RESULT.set(ok);
            CONTEXT.set(new CheckContext(mob, (ServerLevelAccessor) level, spawnData, spawner));
            return true;
        } catch (Throwable t) {
            throw unwrap("Failed to fire MobSpawnEvent.PositionCheck", t);
        }
    }

    public static boolean takeObstructionResult(BooleanSupplier fallback) {
        Boolean stored = OBSTRUCTION_RESULT.get();
        OBSTRUCTION_RESULT.remove();
        CheckContext ctx = CONTEXT.get();
        CONTEXT.remove();
        if (stored == null) {
            return fallback.getAsBoolean();
        }
        if (stored) {
            fallback.getAsBoolean();
            if (ctx != null) {
                try {
                    Object event = fireFinalizeEvent(ctx.mob, ctx.level, ctx.spawnData, ctx.spawner);
                    FINALIZE.set(new FinalizeState(true, event));
                } catch (Throwable t) {
                    throw unwrap("Failed to fire MobSpawnEvent.FinalizeSpawn for spawner", t);
                }
            }
            return true;
        }
        return false;
    }

    private static Object fireFinalizeEvent(Mob mob, ServerLevelAccessor level, SpawnData spawnData,
                                            BaseSpawner spawner) throws Exception {
        if (onFinalizeSpawnSpawner == null) {
            Class<?> factory = Class.forName("net.minecraftforge.event.ForgeEventFactory");
            onFinalizeSpawnSpawner = factory.getMethod("onFinalizeSpawnSpawner", Mob.class, ServerLevelAccessor.class,
                    DifficultyInstance.class, SpawnGroupData.class, CompoundTag.class, BaseSpawner.class);
        }
        return onFinalizeSpawnSpawner.invoke(null, mob, level,
                level.getCurrentDifficultyAt(mob.blockPosition()), null, spawnData.getEntityToSpawn(), spawner);
    }

    public interface FinalizeCaller {
        SpawnGroupData call(DifficultyInstance difficulty, MobSpawnType spawnType, SpawnGroupData spawnData, CompoundTag spawnTag);
    }

    public static SpawnGroupData applyFinalizeSpawn(Mob mob, ServerLevelAccessor level, DifficultyInstance difficulty,
                                                    MobSpawnType spawnType, SpawnGroupData spawnData, CompoundTag spawnTag,
                                                    FinalizeCaller caller) {
        FinalizeState state = FINALIZE.get();
        FINALIZE.remove();
        if (state == null || !state.fired) {
            return caller.call(difficulty, spawnType, spawnData, spawnTag);
        }
        Object event = state.event;
        if (event == null) {
            return spawnData;
        }
        try {
            if (getDifficulty == null) {
                Class<?> ev = event.getClass();
                getDifficulty = ev.getMethod("getDifficulty");
                getSpawnType = ev.getMethod("getSpawnType");
                getSpawnData = ev.getMethod("getSpawnData");
                getSpawnTag = ev.getMethod("getSpawnTag");
            }
            return caller.call(
                    (DifficultyInstance) getDifficulty.invoke(event),
                    (MobSpawnType) getSpawnType.invoke(event),
                    (SpawnGroupData) getSpawnData.invoke(event),
                    (CompoundTag) getSpawnTag.invoke(event));
        } catch (Throwable t) {
            throw unwrap("Failed to apply MobSpawnEvent.FinalizeSpawn fields", t);
        }
    }

    public static void clear() {
        OBSTRUCTION_RESULT.remove();
        CONTEXT.remove();
        FINALIZE.remove();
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
