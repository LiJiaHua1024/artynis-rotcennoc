package io.github.lijiahua1024.rotcennoc.patches.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import io.github.lijiahua1024.rotcennoc.kernel.KernelConfig;
import io.github.lijiahua1024.rotcennoc.patches.bridge.FinalizeSpawnBridge;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.DifficultyInstance;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.entity.SpawnGroupData;
import net.minecraft.world.entity.animal.Cat;
import net.minecraft.world.entity.npc.CatSpawner;
import net.minecraft.world.level.ServerLevelAccessor;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Task 23 catspawn group (CatSpawner#m_35333_ / spawnCat) conflict patch:
 * keeps the vanilla Cat.finalizeSpawn INVOKE so architectury's @Inject at that
 * invocation still applies; the wrapper moves the cat to the spawn position first
 * (Forge MC-147659 fix) and routes finalizeSpawn through ForgeEventFactory.
 */
@Mixin(value = CatSpawner.class, priority = 1500)
public abstract class CatSpawnerConflictMixin {
    @WrapOperation(
            method = "spawnCat",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/entity/animal/Cat;finalizeSpawn(Lnet/minecraft/world/level/ServerLevelAccessor;Lnet/minecraft/world/DifficultyInstance;Lnet/minecraft/world/entity/MobSpawnType;Lnet/minecraft/world/entity/SpawnGroupData;Lnet/minecraft/nbt/CompoundTag;)Lnet/minecraft/world/entity/SpawnGroupData;"
            )
    )
    private static SpawnGroupData artynis$forgeFinalizeSpawn(Cat cat, ServerLevelAccessor level, DifficultyInstance difficulty,
                                                             MobSpawnType spawnType, SpawnGroupData spawnData, CompoundTag spawnTag,
                                                             Operation<SpawnGroupData> original,
                                                             @Local(argsOnly = true) BlockPos pos) {
        if (!KernelConfig.isEnabled()) {
            return original.call(cat, level, difficulty, spawnType, spawnData, spawnTag);
        }
        cat.moveTo(pos, 0.0F, 0.0F);
        return FinalizeSpawnBridge.onFinalizeSpawn(cat, level, difficulty, spawnType, spawnData, spawnTag);
    }
}
