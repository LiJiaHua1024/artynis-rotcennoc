package io.github.lijiahua1024.rotcennoc.testmods.explosion.mixin;

import io.github.lijiahua1024.rotcennoc.testmods.explosion.ExplosionProbeState;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

import java.util.List;

@Mixin(Explosion.class)
abstract class ExplosionProbeMixin {
    @Shadow
    @Final
    private Level level;

    @ModifyVariable(method = "explode", at = @At("STORE"), ordinal = 0)
    public List<Entity> artynis$probeExplode(List<Entity> entities) {
        ExplosionProbeState.handlerCalls++;
        ExplosionProbeState.lastListSize = entities.size();
        return entities;
    }
}
