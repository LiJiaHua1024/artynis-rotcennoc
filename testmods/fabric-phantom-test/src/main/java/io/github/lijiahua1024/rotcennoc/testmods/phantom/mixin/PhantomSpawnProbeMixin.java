package io.github.lijiahua1024.rotcennoc.testmods.phantom.mixin;

import io.github.lijiahua1024.rotcennoc.testmods.phantom.PhantomProbeState;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.stats.ServerStatsCounter;
import net.minecraft.util.RandomSource;
import net.minecraft.world.DifficultyInstance;
import net.minecraft.world.entity.SpawnGroupData;
import net.minecraft.world.entity.monster.Phantom;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.PhantomSpawner;
import net.minecraft.world.level.material.FluidState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.spongepowered.asm.mixin.injection.callback.LocalCapture;

import java.util.Iterator;

@Mixin(PhantomSpawner.class)
abstract class PhantomSpawnProbeMixin {
    @Inject(
            method = "tick",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/entity/monster/Phantom;finalizeSpawn(Lnet/minecraft/world/level/ServerLevelAccessor;Lnet/minecraft/world/DifficultyInstance;Lnet/minecraft/world/entity/MobSpawnType;Lnet/minecraft/world/entity/SpawnGroupData;Lnet/minecraft/nbt/CompoundTag;)Lnet/minecraft/world/entity/SpawnGroupData;",
                    ordinal = 0,
                    shift = At.Shift.BEFORE
            ),
            cancellable = true,
            locals = LocalCapture.CAPTURE_FAILSOFT
    )
    private void artynis$probePhantomSpawn(ServerLevel level, boolean flag, boolean flag1,
                                           CallbackInfoReturnable<Integer> cir, RandomSource random, int i,
                                           Iterator<ServerPlayer> it, ServerPlayer player, BlockPos pos,
                                           DifficultyInstance diff, ServerStatsCounter serverStatsCounter,
                                           int j, int k, BlockPos pos2, BlockState blockState,
                                           FluidState fluidState, SpawnGroupData sgd, int l, int m,
                                           Phantom entity) {
        PhantomProbeState.hits++;
        if (PhantomProbeState.cancel) {
            cir.setReturnValue(0);
            cir.cancel();
        }
    }
}
