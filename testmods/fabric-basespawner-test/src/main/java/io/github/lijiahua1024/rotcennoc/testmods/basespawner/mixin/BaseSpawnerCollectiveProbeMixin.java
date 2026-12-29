package io.github.lijiahua1024.rotcennoc.testmods.basespawner.mixin;

import io.github.lijiahua1024.rotcennoc.testmods.basespawner.BaseSpawnerProbeState;
import net.minecraft.world.level.BaseSpawner;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Mimics collective's @Inject at Mob.checkSpawnObstruction in BaseSpawner.serverTick.
 * Lower priority so it applies before architectury's @Redirect replaces the INVOKE.
 */
@Mixin(value = BaseSpawner.class, priority = 900)
abstract class BaseSpawnerCollectiveProbeMixin {
    @Inject(
            method = "serverTick",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/entity/Mob;checkSpawnObstruction(Lnet/minecraft/world/level/LevelReader;)Z",
                    ordinal = 0
            )
    )
    private void artynis$collective(CallbackInfo ci) {
        BaseSpawnerProbeState.collectiveHits++;
    }
}
