package io.github.lijiahua1024.rotcennoc.testmods.item2ds.mixin;

import io.github.lijiahua1024.rotcennoc.testmods.item2ds.Item2DeadStoreState;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

@Mixin(LivingEntity.class)
public abstract class Item2TravelGravityStoreMixin {
    @ModifyVariable(
            method = "travel(Lnet/minecraft/world/phys/Vec3;)V",
            at = @At(value = "STORE", ordinal = 0)
    )
    private double artynisItem2$zeroGravity(double originalGravity) {
        if (Item2DeadStoreState.ACTIVE.get() && Math.abs(originalGravity - 0.08D) < 1.0E-6D) {
            Item2DeadStoreState.HITS.incrementAndGet();
            return 0.0D;
        }
        return originalGravity;
    }
}
