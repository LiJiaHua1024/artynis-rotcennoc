package io.github.lijiahua1024.rotcennoc.testmods.natural.mixin;

import io.github.lijiahua1024.rotcennoc.testmods.natural.NaturalProbeState;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.NaturalSpawner;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Mimics architectury MixinNaturalSpawner: @Redirect Mob.checkSpawnRules in spawnMobsForChunkGeneration.
 */
@Mixin(NaturalSpawner.class)
abstract class NaturalProbeMixin {
    @Redirect(
            method = "spawnMobsForChunkGeneration(Lnet/minecraft/world/level/ServerLevelAccessor;Lnet/minecraft/core/Holder;Lnet/minecraft/world/level/ChunkPos;Lnet/minecraft/util/RandomSource;)V",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/entity/Mob;checkSpawnRules(Lnet/minecraft/world/level/LevelAccessor;Lnet/minecraft/world/entity/MobSpawnType;)Z",
                    ordinal = 0
            )
    )
    private static boolean artynis$archChunkGen(Mob mob, LevelAccessor level, MobSpawnType type) {
        NaturalProbeState.hits++;
        return mob.checkSpawnRules(level, type);
    }
}
