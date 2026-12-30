package io.github.lijiahua1024.rotcennoc.testmods.basespawner.mixin;

import io.github.lijiahua1024.rotcennoc.testmods.basespawner.BaseSpawnerProbeState;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.level.BaseSpawner;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.LevelReader;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Mimics architectury-api MixinBaseSpawner: @Redirect checkSpawnRules and checkSpawnObstruction.
 */
@Mixin(value = BaseSpawner.class, priority = 1000)
abstract class BaseSpawnerArchProbeMixin {
    @Redirect(
            method = "serverTick",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/entity/Mob;checkSpawnRules(Lnet/minecraft/world/level/LevelAccessor;Lnet/minecraft/world/entity/MobSpawnType;)Z",
                    ordinal = 0
            )
    )
    private boolean artynis$archRules(Mob mob, LevelAccessor level, MobSpawnType type) {
        BaseSpawnerProbeState.rulesRedirects++;
        return mob.checkSpawnRules(level, type) && mob.checkSpawnObstruction(level);
    }

    @Redirect(
            method = "serverTick",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/entity/Mob;checkSpawnObstruction(Lnet/minecraft/world/level/LevelReader;)Z",
                    ordinal = 0
            )
    )
    private boolean artynis$archObstruction(Mob mob, LevelReader level) {
        BaseSpawnerProbeState.obstructionRedirects++;
        return true;
    }
}
