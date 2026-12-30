package io.github.lijiahua1024.rotcennoc.patches.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import io.github.lijiahua1024.rotcennoc.kernel.KernelConfig;
import io.github.lijiahua1024.rotcennoc.patches.bridge.BaseSpawnerBridge;
import net.minecraft.core.BlockPos;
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
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Task 23 basespawner group (BaseSpawner#m_151311_ / serverTick) conflict patch:
 * keeps the vanilla serverTick body and the checkSpawnRules/checkSpawnObstruction calls so
 * architectury's @Redirect and collective's @Inject still apply, while reproducing Forge's
 * MobSpawnEvent.PositionCheck and spawner FinalizeSpawn event semantics.
 */
@Mixin(value = BaseSpawner.class, priority = 1500)
public abstract class BaseSpawnerConflictMixin {
    @WrapOperation(
            method = "serverTick(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/core/BlockPos;)V",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/entity/Mob;checkSpawnRules(Lnet/minecraft/world/level/LevelAccessor;Lnet/minecraft/world/entity/MobSpawnType;)Z",
                    ordinal = 0
            ),
            require = 0
    )
    private boolean artynis$checkSpawnPosition(Mob mob, LevelAccessor level, MobSpawnType type,
                                               Operation<Boolean> original,
                                               @Local SpawnData spawnData) {
        if (!KernelConfig.isEnabled()) {
            return original.call(mob, level, type);
        }
        return BaseSpawnerBridge.checkSpawnPosition(mob, level, type, spawnData, (BaseSpawner) (Object) this,
                () -> original.call(mob, level, type));
    }

    @WrapOperation(
            method = "serverTick(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/core/BlockPos;)V",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/entity/Mob;checkSpawnObstruction(Lnet/minecraft/world/level/LevelReader;)Z",
                    ordinal = 0
            ),
            require = 0
    )
    private boolean artynis$checkSpawnObstruction(Mob mob, LevelReader levelReader, Operation<Boolean> original) {
        if (!KernelConfig.isEnabled()) {
            return original.call(mob, levelReader);
        }
        return BaseSpawnerBridge.takeObstructionResult(() -> original.call(mob, levelReader));
    }

    @WrapOperation(
            method = "serverTick(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/core/BlockPos;)V",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/level/SpawnData;getEntityToSpawn()Lnet/minecraft/nbt/CompoundTag;",
                    ordinal = 1
            )
    )
    private CompoundTag artynis$fireFinalizeSpawn(SpawnData spawnData, Operation<CompoundTag> original,
                                                  @Local Mob mob,
                                                  @Local(argsOnly = true) ServerLevel level) {
        CompoundTag tag = original.call(spawnData);
        if (!KernelConfig.isEnabled()) {
            return tag;
        }
        return BaseSpawnerBridge.fireFinalizeSpawn(mob, level, spawnData, (BaseSpawner) (Object) this, tag);
    }

    @WrapOperation(
            method = "serverTick(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/core/BlockPos;)V",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/entity/Mob;finalizeSpawn(Lnet/minecraft/world/level/ServerLevelAccessor;Lnet/minecraft/world/DifficultyInstance;Lnet/minecraft/world/entity/MobSpawnType;Lnet/minecraft/world/entity/SpawnGroupData;Lnet/minecraft/nbt/CompoundTag;)Lnet/minecraft/world/entity/SpawnGroupData;"
            )
    )
    private SpawnGroupData artynis$forgeFinalizeSpawn(Mob mob, ServerLevelAccessor level, DifficultyInstance difficulty,
                                                      MobSpawnType spawnType, SpawnGroupData spawnData, CompoundTag spawnTag,
                                                      Operation<SpawnGroupData> original) {
        if (!KernelConfig.isEnabled()) {
            return original.call(mob, level, difficulty, spawnType, spawnData, spawnTag);
        }
        return BaseSpawnerBridge.applyFinalizeSpawn(mob, level, difficulty, spawnType, spawnData, spawnTag,
                (d, t, sd, st) -> original.call(mob, level, d, t, sd, st));
    }

    @Inject(
            method = "serverTick(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/core/BlockPos;)V",
            at = @At("RETURN")
    )
    private void artynis$clearBridge(ServerLevel level, BlockPos pos, CallbackInfo ci) {
        BaseSpawnerBridge.clear();
    }
}
