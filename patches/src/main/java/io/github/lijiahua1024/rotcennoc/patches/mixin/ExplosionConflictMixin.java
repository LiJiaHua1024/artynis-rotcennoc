package io.github.lijiahua1024.rotcennoc.patches.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import io.github.lijiahua1024.rotcennoc.kernel.KernelConfig;
import io.github.lijiahua1024.rotcennoc.patches.bridge.ExplosionBridge;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

import java.util.List;

/**
 * Task 23 explosion group (Explosion#m_46061_ / explode) conflict patch:
 * keeps the vanilla body so puzzles-lib's {@code @ModifyVariable(method="explode", at=@At("STORE"),
 * ordinal=0)} still applies, while posting Forge's ExplosionEvent.Detonate right after the
 * affected entity list is gathered.
 */
@Mixin(value = Explosion.class, priority = 1500)
public abstract class ExplosionConflictMixin {
    @Shadow
    private float radius;

    @WrapOperation(
            method = "explode",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/Level;getEntities(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/phys/AABB;)Ljava/util/List;")
    )
    private List<Entity> artynis$forgeExplosionDetonate(Level level, Entity source, AABB area, Operation<List<Entity>> original) {
        List<Entity> entities = original.call(level, source, area);
        if (KernelConfig.isEnabled()) {
            ExplosionBridge.onExplosionDetonate(level, (Explosion) (Object) this, entities, (double) (this.radius * 2.0F));
        }
        return entities;
    }
}
