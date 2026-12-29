package io.github.lijiahua1024.rotcennoc.patches.bridge;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.DifficultyInstance;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.entity.SpawnGroupData;
import net.minecraft.world.level.ServerLevelAccessor;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

/**
 * Task 23 catspawn/phantom group bridge: invokes Forge's ForgeEventFactory#onFinalizeSpawn
 * replacement for vanilla Mob#finalizeSpawn calls.
 */
public final class FinalizeSpawnBridge {
    private static volatile MethodHandle onFinalizeSpawn;

    private FinalizeSpawnBridge() {
    }

    public static SpawnGroupData onFinalizeSpawn(Mob mob, ServerLevelAccessor level, DifficultyInstance difficulty,
                                                 MobSpawnType spawnType, SpawnGroupData spawnData, CompoundTag spawnTag) {
        try {
            MethodHandle mh = onFinalizeSpawn;
            if (mh == null) {
                Class<?> factory = Class.forName("net.minecraftforge.event.ForgeEventFactory");
                mh = MethodHandles.publicLookup().findStatic(
                        factory, "onFinalizeSpawn",
                        MethodType.methodType(SpawnGroupData.class, Mob.class, ServerLevelAccessor.class,
                                DifficultyInstance.class, MobSpawnType.class, SpawnGroupData.class, CompoundTag.class));
                onFinalizeSpawn = mh;
            }
            return (SpawnGroupData) mh.invokeExact(mob, level, difficulty, spawnType, spawnData, spawnTag);
        } catch (Throwable t) {
            if (t instanceof RuntimeException re) {
                throw re;
            }
            if (t instanceof Error err) {
                throw err;
            }
            throw new IllegalStateException("Failed to invoke ForgeEventFactory#onFinalizeSpawn", t);
        }
    }
}
