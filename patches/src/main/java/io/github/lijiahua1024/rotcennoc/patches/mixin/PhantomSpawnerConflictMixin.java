package io.github.lijiahua1024.rotcennoc.patches.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import io.github.lijiahua1024.rotcennoc.kernel.KernelConfig;
import io.github.lijiahua1024.rotcennoc.patches.bridge.FinalizeSpawnBridge;
import io.github.lijiahua1024.rotcennoc.patches.bridge.PhantomSpawnerBridge;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.RandomSource;
import net.minecraft.world.DifficultyInstance;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.entity.SpawnGroupData;
import net.minecraft.world.entity.monster.Phantom;
import net.minecraft.world.level.ServerLevelAccessor;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.levelgen.PhantomSpawner;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Task 23 phantom group (PhantomSpawner#m_7995_ / tick) conflict patch:
 * keeps the vanilla tick body and the Phantom.finalizeSpawn INVOKE so architectury's
 * @Inject at that invocation still applies, while reproducing Forge's
 * PlayerSpawnPhantomsEvent, difficulty hoisting, random order and finalizeSpawn redirect.
 */
@Mixin(value = PhantomSpawner.class, priority = 1500)
public abstract class PhantomSpawnerConflictMixin {
    @WrapOperation(
            method = "tick",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ServerPlayer;blockPosition()Lnet/minecraft/core/BlockPos;")
    )
    private static BlockPos artynis$beginPhantoms(ServerPlayer player, Operation<BlockPos> original,
                                                   @Local(argsOnly = true) ServerLevel level,
                                                   @Local RandomSource random) {
        BlockPos pos = original.call(player);
        if (KernelConfig.isEnabled()) {
            PhantomSpawnerBridge.begin(level, player, pos, random);
        }
        return pos;
    }

    @WrapOperation(
            method = "tick",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/dimension/DimensionType;hasSkyLight()Z")
    )
    private static boolean artynis$skyLight(DimensionType type, Operation<Boolean> original) {
        boolean real = original.call(type);
        if (!KernelConfig.isEnabled()) {
            return real;
        }
        int result = PhantomSpawnerBridge.result();
        if (result == 2) {
            return true;
        }
        if (result == 1) {
            return false;
        }
        return real;
    }

    @WrapOperation(
            method = "tick",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ServerLevel;canSeeSky(Lnet/minecraft/core/BlockPos;)Z")
    )
    private static boolean artynis$canSeeSky(ServerLevel level, BlockPos pos, Operation<Boolean> original) {
        boolean real = original.call(level, pos);
        if (!KernelConfig.isEnabled()) {
            return real;
        }
        return PhantomSpawnerBridge.result() == 2 ? false : real;
    }

    @WrapOperation(
            method = "tick",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ServerLevel;getCurrentDifficultyAt(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/DifficultyInstance;")
    )
    private static DifficultyInstance artynis$difficulty(ServerLevel level, BlockPos pos, Operation<DifficultyInstance> original) {
        if (KernelConfig.isEnabled()) {
            DifficultyInstance stored = PhantomSpawnerBridge.difficulty();
            if (stored != null) {
                return stored;
            }
        }
        return original.call(level, pos);
    }

    @WrapOperation(
            method = "tick",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/util/RandomSource;nextInt(I)I", ordinal = 1)
    )
    private static int artynis$skipRestCheck(RandomSource random, int bound, Operation<Integer> original) {
        if (KernelConfig.isEnabled() && PhantomSpawnerBridge.result() == 1) {
            return 72000;
        }
        return original.call(random, bound);
    }

    @WrapOperation(
            method = "tick",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/util/RandomSource;nextInt(I)I", ordinal = 5)
    )
    private static int artynis$phantomsToSpawn(RandomSource random, int bound, Operation<Integer> original) {
        if (KernelConfig.isEnabled() && PhantomSpawnerBridge.hasState()) {
            return PhantomSpawnerBridge.phantomsToSpawn() - 1;
        }
        return original.call(random, bound);
    }

    @WrapOperation(
            method = "tick",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/monster/Phantom;finalizeSpawn(Lnet/minecraft/world/level/ServerLevelAccessor;Lnet/minecraft/world/DifficultyInstance;Lnet/minecraft/world/entity/MobSpawnType;Lnet/minecraft/world/entity/SpawnGroupData;Lnet/minecraft/nbt/CompoundTag;)Lnet/minecraft/world/entity/SpawnGroupData;")
    )
    private static SpawnGroupData artynis$forgeFinalizeSpawn(Phantom phantom, ServerLevelAccessor level, DifficultyInstance difficulty,
                                                             MobSpawnType spawnType, SpawnGroupData spawnData, CompoundTag spawnTag,
                                                             Operation<SpawnGroupData> original) {
        if (!KernelConfig.isEnabled()) {
            return original.call(phantom, level, difficulty, spawnType, spawnData, spawnTag);
        }
        return FinalizeSpawnBridge.onFinalizeSpawn(phantom, level, difficulty, spawnType, spawnData, spawnTag);
    }

    @Inject(method = "tick", at = @At("RETURN"))
    private void artynis$clearState(ServerLevel level, boolean flag, boolean flag1, CallbackInfoReturnable<Integer> cir) {
        PhantomSpawnerBridge.clear();
    }
}
